package dittocad.model.evaluation

import dittocad.exchange.archive.PackedText
import dittocad.exchange.step.ImportedSolid
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.Tasks
import dittocad.kernel.construct.NearRound
import dittocad.kernel.construct.NearRounds
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.Feature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId

/**
 * A rounded edge that a file holds as free-form [faces], named as the volume [body] of [part] has them, and that can be
 * made the true fillet of [radius] millimetres it stands for: no point of it lies more than [off] millimetres off that.
 */
class NearFillet internal constructor(
    val part: PartId,
    val body: BodyId,
    val faces: List<FaceName>,
    edge: List<NearRound>,
    private val exact: ExactSolid,
) {
    val radius: Double = edge.first().radius
    val off: Double = edge.maxOf { it.off }

    /**
     * The solid of the file [step] with this edge and every other found with it made, where [asked] is all of them: worked
     * out in finding them.
     */
    internal fun madeWith(asked: List<NearFillet>, step: PackedText): ExactSolid? =
        exact.takeIf { it.source == step && asked.all { edge -> edge.exact === it } && asked.size == it.edges.size }
}

/** A [document] with rounded edges made Fillets, and how many of those asked for are [left] as the file has them. */
class FilletsMade(val document: Document, val left: Int)

/**
 * The rounded edges this document's files hold as free-form faces that are nearly fillets ([NEAR_FILLET]), each that can
 * be made one with its solid sound and as smooth as it was: what the user is asked about once a file is open. It tries
 * each, so it is asked for apart from opening the file, where the interface does not wait. [among] are the parts looked
 * at, those a file was just imported into, or else all.
 */
fun Document.nearFillets(evaluator: Evaluator, tasks: Tasks = Tasks.ONE_BY_ONE, among: Set<PartId>? = null): List<NearFillet> {
    val held = solidsRead(evaluator).filter { among == null || it.part.id in among }
    val solids = held.distinctBy { it.read.step }
    val exact = solids.map { it.read.step }.zip(tasks.all(solids.map { { it.exactly(NEAR_FILLET) } })).toMap()
    return held.flatMap { at ->
        val made = exact[at.read.step] ?: return@flatMap emptyList()
        made.edges.map { edge ->
            val faces = edge.map { FaceName(at.scope + it.face.value) }
            NearFillet(at.part.id, BodyId.of(at.feature.id), faces, edge, made)
        }
    }
}

/**
 * This document with [edges] ([nearFillets]) made the fillets they stand for, each a Fillet as every other of the file
 * (Model: closed kinds, kinds the part already has): the file each solid is stored as is written again with the exact
 * fillet in the place of its free-form faces, so it is what an export holds too. An edge whose faces are gone, or whose
 * part would no longer be made as it was, stays as it is.
 */
fun Document.withFilletsMade(edges: List<NearFillet>, evaluator: Evaluator): FilletsMade {
    val wanted = edges.groupBy { it.part to it.body }
    val left = edges.toMutableSet()
    val made = solidsRead(evaluator).fold(this) { document, at ->
        val asked = wanted[at.part.id to BodyId.of(at.feature.id)] ?: return@fold document
        val faces = asked.flatMapTo(LinkedHashSet()) { edge -> edge.faces.map { FaceName(it.value.removePrefix(at.scope)) } }
        val exact = asked.first().madeWith(asked, at.read.step) ?: at.exactly(NEAR_FILLET, faces) ?: return@fold document
        val part = document.part(at.part.id).written(at, exact.step).withFilletsOn(at.feature.id, exact.solid.body, exact.faces)
        val next = evaluator.untroubled(document, at, part) ?: return@fold document
        left -= asked.filter { edge -> edge.faces.all { FaceName(it.value.removePrefix(at.scope)) in exact.faces } }.toSet()
        next
    }
    return FilletsMade(made, left.size)
}

/**
 * This document, being read from a file, with the free-form rounded edges of its solids that are fillets as near as the
 * document counts, its own number of decimals, made exactly those: no user could tell them from one, so none is asked.
 */
internal fun Document.withFilletsExact(evaluator: Evaluator, tasks: Tasks): Document {
    val held = solidsRead(evaluator)
    val solids = held.distinctBy { it.read.step }
    val exact = solids.map { it.read.step }.zip(tasks.all(solids.map { { it.exactly("1e-$decimals".toDouble()) } })).toMap()
    return held.fold(this) { document, at ->
        val step = exact[at.read.step]?.step ?: return@fold document
        document.copy(parts = document.parts.map { if (it.id == at.part.id) it.written(at, step) else it })
    }
}

/** [solid], read by [feature] of [part] from the file it holds, [read], its faces named under [scope] in the part. */
private class SolidRead(val part: Part, val feature: Feature, val read: ImportedFeature, val solid: ImportedSolid) {
    val scope = "${feature.id.value}/"
}

/** The solids of this document's own parts each read from a file as it stands: none of its faces moved or rotated since. */
private fun Document.solidsRead(evaluator: Evaluator): List<SolidRead> {
    evaluator.readAhead(this)
    return parts.filter { it.link == null }.flatMap { part ->
        part.features.filter { it.faceLocations.isEmpty() && it.faceRotations.isEmpty() && !it.suppressed }.mapNotNull { feature ->
            val read = (feature.definition as? ImportedFeature)?.takeIf { it.fromFile && it.placing != null } ?: return@mapNotNull null
            evaluator.files.kept(part, read.step)?.singleOrNull()?.let { SolidRead(part, feature, read, it) }
        }
    }
}

private fun Part.written(at: SolidRead, step: PackedText): Part = updating(at.feature.id) {
    it.copy(definition = at.read.copy(step = step))
}

/**
 * [document] with [part], its solid [at] made anew: null where the part would no longer be made as it was. A Fillet the
 * file only seemed to have goes: a wall between two free-form roundings reads as a round until those are fillets.
 */
private fun Evaluator.untroubled(document: Document, at: SolidRead, part: Part): Document? {
    val with = { made: Part -> document.copy(parts = document.parts.map { if (it.id == made.id) made else it }) }
    val before = troubled(document, part.id)
    val fresh = troubled(with(part), part.id) - before
    val seeming = fresh.mapNotNullTo(LinkedHashSet()) { it.first }
    if (!part.standAsFiled(seeming, at.scope, at.solid.body)) return null
    return with(part.removing(seeming)).takeIf { fresh.isEmpty() || before.containsAll(troubled(it, part.id)) }
}

/** The features of [part] in [document] this cannot make as they are asked for. */
private fun Evaluator.troubled(document: Document, part: PartId) =
    evaluate(document, part).problems.mapTo(LinkedHashSet()) { it.feature to it.message }

/**
 * A solid of the file [source] with rounded edges made exact: the file, [step], it reads as [solid] from, and those [edges],
 * each the faces one fillet runs through.
 */
internal class ExactSolid(val source: PackedText, val step: PackedText, val solid: ImportedSolid, val edges: List<List<NearRound>>) {
    val faces: Set<FaceName> = edges.flatten().mapTo(LinkedHashSet()) { it.face }
}

/**
 * This solid with its free-form rounded edges within [upTo] millimetres of a fillet, those of [among] alone where given,
 * made exact and written as a file: null where there is none, or where the file reads as any of them no fillet.
 */
private fun SolidRead.exactly(upTo: Double, among: Set<FaceName>? = null): ExactSolid? {
    val near = NearRounds.of(solid.body, upTo).filter { among == null || it.face in among }
    val exact = NearRounds.exact(solid.body, near)
    if (exact.made.isEmpty()) return null
    val colours = solid.faceColours.filterKeys { exact.body.faceCalled(it) != null }
    val text = StepExport.writeOne(StepSolid(solid.name, exact.body, solid.colour, colours, solid.accuracy))
    val file = StepImport.read(text).singleOrNull()
    val blends = file?.let { blendsOf(it.body, Tolerance.DEFAULT.over(it.body)).first }.orEmpty()
    val edges = exact.made.groupBy { round -> blends.firstOrNull { round.face in it.faces } }
    return if (file == null || null in edges) null else ExactSolid(read.step, PackedText.of(text), file, edges.values.toList())
}

/** How far off a true fillet, in millimetres, a rounded edge may lie to be asked about: further off, some are no fillets. */
private const val NEAR_FILLET = 0.02
