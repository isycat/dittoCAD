package dittocad.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.text.input.TextFieldValue
import dittocad.code.kotlin.KotlinScripts
import dittocad.drawing.DrawingEvaluator
import dittocad.drawing.DrawnDrawing
import dittocad.drawing.SheetLayout
import dittocad.exchange.sheet.SheetPicture
import dittocad.kernel.check.areaMoments
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.letGoOfReads
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DrawingId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.LockedThing
import dittocad.model.document.Operation
import dittocad.model.document.Parameter
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.SnapLink
import dittocad.model.document.importChanged
import dittocad.model.document.keepingImportValues
import dittocad.model.document.lockedChanged
import dittocad.model.document.lockedPartChanged
import dittocad.model.document.parametersAbove
import dittocad.model.document.partFound
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.MIRROR_IMAGE
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.TargetChange
import dittocad.model.evaluation.TargetsBefore
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.buildsOn
import dittocad.model.evaluation.changedFrom
import dittocad.model.evaluation.elementMaking
import dittocad.model.evaluation.followingInstances
import dittocad.model.evaluation.isMirrorImage
import dittocad.model.evaluation.leadSharedWith
import dittocad.model.evaluation.linksAcrossParts
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.sketchBuildsOn
import dittocad.model.evaluation.solidsRead
import dittocad.model.evaluation.solvedAs
import dittocad.model.evaluation.sourceOf
import dittocad.numbers.Message
import dittocad.numbers.Notation
import dittocad.ui.Session.Lead
import dittocad.ui.Session.MadeDrawing
import dittocad.ui.Session.Meshes
import dittocad.ui.Session.PartResult
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBodies
import dittocad.viewport.SceneBody
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * What makes the results an evaluation of a session's document shows: each part as its features make it, or carried on
 * from the evaluation before, its volumes meshed, the mirror images, the joints' placing and the drawings open. It runs
 * where the session's evaluations run, never on the window's thread but for a drag's step in an open sketch.
 */
internal class PartsMaking(private val session: Session) {
    // The sketch of a drag in an open sketch, solved on the UI thread step by step, apart from the engine's evaluator.
    private val sketching = Evaluator(scripts = session.engineScripts, tasks = SideBySide)

    // Drawings are made where parts are evaluated, after them, each view projected again only when its part changed.
    private val drawings = DrawingEvaluator()

    // How long the parts evaluated side by side as the document opened took, all of them ([madeAsFeaturesMake]).
    private var evaluatedAhead = Duration.ZERO

    // The meshes of the files' solids made as the document opened ([meshAhead]), let go once its parts are made.
    private var meshedAhead: Map<Body, BodyMesh> = emptyMap()

    /**
     * The meshes of every solid the files of [document] hold, made side by side: each part that holds one stands for it
     * moved, so meshes it as its source. Made part by part, each part's one volume was meshed on one processor while
     * the rest waited; a solid a part changes is meshed again as it is made. What meshing read of a solid's shapes is let
     * go as soon as it is meshed, not held till the document first rests: held, the RC buggy's opening peaked 140 MB
     * higher (2026-12-23). The open part's solids keep theirs, as dragging its faces reads it.
     */
    private fun meshAhead(document: Document): Map<Body, BodyMesh> {
        val solids = session.evaluator.solidsRead(document).filter { it.motion == null }
        val open = document.partFound(session.active)?.let { session.evaluator.solidsRead(it).toHashSet() }.orEmpty()
        val counted = session.countsMeshing(solids.size)
        val meshed = inParallel(solids) { solid ->
            (solid to Tessellator(Session.CHORD_TOLERANCE, tasks = SideBySide).mesh(solid)).also {
                counted()
                if (solid !in open) solid.letGoOfReads()
            }
        }
        session.solidsLetGoAhead += solids.count { it !in open }
        session.bodiesMeshed += solids.size
        session.bodiesMeshedAhead += solids.size
        return meshed.mapNotNull { (solid, mesh) -> (mesh as? Outcome.Done)?.let { solid to it.value } }.toMap()
    }

    /**
     * Evaluates every part of [next], taking from [previous] the result of each part neither it nor the document's
     * parameters changed. A step of a drag, [dragging], evaluates a part in passing ([Evaluator.evaluate]); what that
     * left out of its order is evaluated again once the drag is over.
     */
    fun evaluate(next: Document, previous: Evaluated?, drawn: Set<DrawingId>, shown: Notation, dragging: Boolean): Evaluated {
        val start = TimeSource.Monotonic.markNow()
        // Every part's files at once, on every processor, before the parts are evaluated one by one: part of making them.
        val reading = TimeSource.Monotonic.markNow()
        session.evaluator.readAhead(next)
        // Opening, every file's solids meshed at once, side by side: each part that holds one moves its mesh.
        if (previous == null) meshedAhead = meshAhead(next)
        val read = reading.elapsedNow()
        val carried = previous?.let { before ->
            next.evaluationCarriedOn(before, dragging, session.unevaluated.evaluation, shown) { indexed, across, was, reflected ->
                if (reflected) {
                    mirrorImage(next, indexed, was, dragging, shown)
                } else {
                    was?.keptFor(next, indexed, dragging, across)
                        ?: evaluatePart(next, indexed.value, colourOf(indexed.value.id), dragging, shown, was, across = across).also {
                            session.partsEvaluated++
                        }
                }
            }
        }
        session.partsGoneOver += carried?.goneOver ?: next.parts.size
        val mirrored = carried?.mirrored ?: mirrorImages(next, previous, dragging, shown)
        val (made, parts, placing) = carried?.let { Triple(it.made, it.parts, it.placing) }
            ?: next.madeAndPlaced(mirrored, session.unevaluated.evaluation, previous?.placing, shown) { placed, first ->
                madeAsFeaturesMake(next, previous, dragging, shown, placed, first)
            }
        val drawingsMade = next.drawings.filter { it.id in drawn }.associate { drawing ->
            val drawn = drawings.evaluate(drawing, parts[drawing.part]?.evaluation, Units.onModelOf(shown))
            val partName = next.partsById[drawing.part]?.name ?: drawing.part.value
            drawing.id to MadeDrawing(drawn, SheetLayout.picture(drawn, partName))
        }
        meshedAhead = emptyMap()
        val making = made.values.fold(read + evaluatedAhead) { sum, part -> sum + part.making }
        evaluatedAhead = Duration.ZERO
        return Evaluated(
            parts,
            start.elapsedNow(),
            drawingsMade,
            making,
            placing,
            document = next,
            made = made,
            mirrored = mirrored,
            atRest = !dragging,
            previous = previous,
        )
    }

    /**
     * Each part not a linked instance as its features make it: a linked instance is its source's result, made and meshed
     * once however many instances stand for it; a part made reflected is made as its features make it only where a part
     * shows it so.
     */
    private fun madeAsFeaturesMake(
        next: Document,
        previous: Evaluated?,
        dragging: Boolean,
        writes: Notation,
        placed: ((PartId) -> Transform)? = null,
        first: Map<PartId, PartResult> = emptyMap(),
    ): Map<PartId, PartResult> {
        val parts = next.madeAsFeatures()
        // Opening, where no part reads another, every part is evaluated at once, side by side; each is then made of its
        // evaluation, meshed and painted, one after another as before.
        val opening = previous == null && !dragging && placed == null && first.isEmpty() && !next.linksAcrossParts
        val evaluating = TimeSource.Monotonic.markNow()
        val ahead = if (opening) session.evaluator.evaluateAllAsMade(next, parts.map { it.value.id }, writes) else emptyMap()
        // Counted as making, as each part's own evaluation is.
        if (opening) evaluatedAhead += evaluating.elapsedNow()
        return next.madeInLinkOrder(parts, placed) { indexed, across, made ->
            // Looked up by the id's text: each of a large file's parts was boxed to look up at each step of a drag.
            val part = indexed.value
            val before = made[part.id] ?: first[part.id] ?: previous?.resultOf(part.id)
            before?.keptFor(next, indexed, dragging, across)
                ?: evaluatePart(next, part, colourOf(part.id), dragging, writes, before, across = across, ahead = ahead[part.id])
                    .also { session.partsEvaluated++ }
        }
    }

    /**
     * Each mirror image's result: its source's evaluation reflected, and meshed as that, made again only as the source
     * changes.
     */
    private fun mirrorImages(next: Document, previous: Evaluated?, dragging: Boolean, writes: Notation): Map<PartId, PartResult> =
        next.parts.withIndex().filter { next.isMirrorImage(it.value.id) }.associate { image ->
            image.value.id to mirrorImage(next, image, previous?.parts?.get(image.value.id), dragging, writes)
        }

    /** Mirror image [image] of [next], by its place among the parts: its source's evaluation reflected, as [before] where that stands for it. */
    private fun mirrorImage(next: Document, image: IndexedValue<Part>, before: PartResult?, dragging: Boolean, writes: Notation) =
        next.part(next.sourceOf(image.value.id)).let { source ->
            val colour = colourOf(image.value.id)
            before?.imageKeptFor(next, source, colour, dragging)
                ?: evaluatePart(next, source, colour, dragging, writes, before, reflected = true).also { session.partsEvaluated++ }
        }

    /**
     * Evaluates [part] of [document], its bodies coloured from [colours] along the palette; a body the evaluator hands
     * back as it was in [previous], unchanged by the edit, keeps the mesh it had there and the faces it could not draw,
     * so an edit meshes only what it changed. A step of a drag, [dragging], is evaluated in passing.
     */
    private fun evaluatePart(
        document: Document,
        part: Part,
        colours: Int,
        dragging: Boolean,
        writes: Notation,
        previous: PartResult? = null,
        reflected: Boolean = false,
        across: Map<SnapLink, SnapLink> = emptyMap(),
        ahead: Evaluation? = null,
    ): PartResult {
        val making = TimeSource.Monotonic.markNow()
        val evaluated = checkNotNull(
            ahead ?: session.evaluator.evaluateAsMade(document, part.id, dragging, writes = writes, across = across),
        )
            .reflectedWhere(reflected)
        val made = making.elapsedNow()
        // Each part's colours start further along the palette, so parts side by side tell apart.
        val painting = Painting(part, evaluated, colours, Session.PALETTE)
        val taken = takenIn(evaluated, painting, carriedOn(evaluated, colours, dragging, previous, reflected), previous, dragging)
        val lead = taken.lead
        val meshes = taken.meshes
        // A face that cannot be drawn is named as the user calls it, in the user's words, as every problem is.
        val refused = taken.refused.map { Names.inProblem(part, it) }
        return PartResult(
            // The part as made: with the numbers the links it holds were solved to, which the window writes into it.
            part.solvedAs(evaluated),
            document.parametersAbove(part.id),
            evaluated.withProblems(refused),
            Scene(lead?.scene?.then(taken.drawn) ?: SceneBodies(taken.drawn), SceneBodies.NONE),
            colours,
            meshes,
            painting,
            made,
            reflected,
            document.linksReadBy(part.id, across),
            lead,
        )
    }

    /**
     * What the window makes of [evaluated]'s volumes, painted by [painting]: where [found] carries on what [previous]
     * found of its first volumes, those made anew in their places drawn in them and those after them alone meshed and
     * drawn; else all of them, those [found] made meshed once. A step of a drag, [dragging], is meshed in passing.
     */
    private fun takenIn(
        evaluated: Evaluation,
        painting: Painting,
        found: VolumesCarried?,
        previous: PartResult?,
        dragging: Boolean,
    ): TakenIn {
        // Made for each result: the first evaluation runs as the session is made, before what is declared after it.
        val carried = found?.let { Meshing().of(it.bodies.standing(), previous, dragging, it.sources) }
        val drawn = carried?.let { meshed ->
            painting.sceneOf(checkNotNull(found).bodies) { meshed.byBody.getValue(it).first }.keepingBodiesOf(previous?.scene)
        }
        // The volumes an edit made anew in their places drawn in them, where they draw as many faces as those they stand in for.
        val lead = found?.let { it.lead.patched(checkNotNull(drawn).subList(0, it.replaced.size), it.was, checkNotNull(carried)) }
        if (found != null && lead != null) {
            val meshed = checkNotNull(carried)
            val meshes = Meshes(JoinedMap(lead.meshes, meshed.byBody), meshed.sources, lead.passing || meshed.passing)
            val refused = lead.refused + found.after.values.flatMap { meshed.byBody.getValue(it.solid).second }
            return TakenIn(lead, checkNotNull(drawn).let { it.subList(found.replaced.size, it.size) }, meshes, refused)
        }
        val meshed = Meshing().of(evaluated.bodies.standing(), previous, dragging, null, carried)
        val all = painting.sceneOf(evaluated.bodies) { meshed.byBody.getValue(it).first }.keepingBodiesOf(previous?.scene)
        return TakenIn(null, all, meshed, meshed.byBody.values.flatMap { it.second })
    }

    /** What [takenIn] made: what was carried on, [lead], the volumes [drawn] after it, all their [meshes], and the faces [refused]. */
    private class TakenIn(val lead: Lead?, val drawn: List<SceneBody>, val meshes: Meshes, val refused: List<Problem>)

    /** Meshes the bodies of each part's result, keeping what the result before it meshed. */
    private inner class Meshing {
        /** [body]'s mesh moved from its source's, among [found] or [kept], else meshed itself. */
        private fun movedOrMeshed(body: Body, kept: (Body) -> BodyMesh?, found: HashMap<Body, BodyMesh>): Pair<BodyMesh, List<Problem>> =
            movedMeshOf(body, kept, found)?.let { it to emptyList() } ?: meshOf(body).also { session.bodiesMeshed++ }

        /**
         * [bodies]' meshes: those [previous] has, kept, and the rest meshed, each body moved from another as that other, once,
         * and each other body itself; all of it at once, on as many processors as the platform has, each body on its own.
         * [sources] holds the meshes others are moved from, as found so far, and [also] those made for this result already.
         */
        fun of(
            bodies: Map<BodyId, Body>,
            previous: PartResult?,
            dragging: Boolean,
            sources: HashMap<Body, BodyMesh>?,
            also: Meshes? = null,
        ): Meshes {
            val meshed = previous?.meshes?.byBody.orEmpty()
            val made = also?.byBody.orEmpty()
            // A mesh a step of a drag patched is shown for no volume once the drag is over; one just made, [also], is kept.
            val before = { body: Body -> made[body] ?: meshed[body]?.takeIf { dragging || !it.first.passing } }
            // A source's mesh is kept as it was: one meshed as a source, or as a body shown where it stood, as each volume of a
            // group is until the group first moves (report 551: the first move of a group meshed all it holds again).
            val keptSources = previous?.meshes?.sources.orEmpty()
            val kept = { body: Body -> before(body)?.first ?: keptSources[body] ?: meshedAhead[body] }
            val anew = bodies.entries.filter { (_, body) -> before(body) == null }
            val sourcesWanted = anew.mapNotNull { it.value.motion?.source }.distinct().filter { kept(it) == null }
            val plain = anew.filter { it.value.motion == null }
            val count = sourcesWanted.size + plain.size
            // While the document opens, each volume meshed is counted where the user sees it.
            val counted = session.countsMeshing(count)
            val meshedSources = inParallel(sourcesWanted) { source ->
                (source to Tessellator(Session.CHORD_TOLERANCE, tasks = SideBySide).mesh(source)).also { counted() }
            }
            // A body an edit made anew keeps the meshes of the faces the edit left as they were.
            val was = previous?.evaluation?.bodies.orEmpty()
            val meshedPlain = inParallel(plain) { (id, body) ->
                (body to meshOf(body, was[id]?.solid?.let(meshed::get)?.first, dragging)).also { counted() }
            }.toMap()
            session.bodiesMeshed += sourcesWanted.size + plain.size
            val found = sources ?: HashMap()
            meshedSources.forEach { (source, mesh) -> (mesh as? Outcome.Done)?.let { found[source] = it.value } }
            val meshes = bodies.values.associateWith { body ->
                before(body) ?: meshedPlain[body] ?: movedOrMeshed(body, kept, found)
            }
            keepSources(bodies.values, kept, found)
            return Meshes(meshes, found, meshes.values.any { it.first.passing })
        }
    }

    /**
     * [part] as a step of a drag in its open sketch [sketch] shows it at once: the sketch, and the steps before the first
     * that reads it, evaluated by [sketching] on this thread, over the volumes [previous] shows. It stands for the part
     * [previous] was made of, so the engine still evaluates [part]; and it is not at rest. Null where [sketch] is not
     * [part]'s, or nothing reads it.
     */
    fun sketchedAlone(document: Document, part: Part, sketch: FeatureId, previous: PartResult): PartResult? {
        if (part.featureOrNull(sketch) == null) return null
        val order = previous.evaluation.order
        // From the first step that sweeps or reads the sketch on, all is left to the engine: none of it moves the sketch.
        // A sketch nothing reads is solved here all the same, after the last step it is drawn on or its links hold it to
        // (SK-13: a point linked to a face keeps to it in each step), never left to the engine alone: what reads it at
        // once, as each step of Fully define, finds it as it is now.
        val reads = order.indexOfFirst { part.featureOrNull(it)?.definition?.sketchesRead?.contains(sketch) == true }
        val first = reads.takeIf { it >= 0 } ?: (document.sketchBuildsOn(part, sketch).maxOfOrNull(order::indexOf)?.plus(1) ?: 0)
        val held = order.drop(first).toSet()
        val drawn = part.copy(features = part.features.filter { it.id !in held })
        val sketched = sketching.evaluate(document.updatingPart(part.id) { drawn }, part.id, true)
        session.sketchSteps++
        return previous.withSketchesOf(sketched)
    }
}

/** This evaluation as a mirror image shows it, where [reflected]; else as it is. */
private fun Evaluation.reflectedWhere(reflected: Boolean): Evaluation = if (reflected) movedBy(MIRROR_IMAGE) else this

/**
 * Every source one of [bodies] is moved from keeps the mesh it had in [kept] among [sources], for the next edit to move
 * again, however this one found the body's own mesh: kept as it was, a source not asked for would be lost (report 551).
 */
private fun keepSources(bodies: Collection<Body>, kept: (Body) -> BodyMesh?, sources: MutableMap<Body, BodyMesh>) =
    bodies.forEach { body -> body.motion?.source?.let { source -> kept(source)?.let { sources.getOrPut(source) { it } } } }

/**
 * [this], made before, for [placed], a part of [next] by its place among them, where it stands for it: as it is, or
 * reshown where only how the part is named and coloured changed; null where the part is made anew.
 */
private fun Session.PartResult.keptFor(
    next: Document,
    placed: IndexedValue<Part>,
    dragging: Boolean,
    across: Map<SnapLink, SnapLink> = emptyMap(),
): Session.PartResult? {
    val part = placed.value
    if (evaluation.provisional || !standsFor(next, part, dragging, across)) return null
    val colour = colourOf(part.id)
    return if ((this.part === part || this.part == part) && colours == colour) this else reshown(this, part, colour)
}

/**
 * Whether this result stands for [part] of [next] as made: a part renamed, moved to another assembly or coloured anew as
 * parts before it come and go is made as it was, shown again from what it made, never evaluated or meshed again. Compared
 * as the very part first: each of a large file's parts was copied to compare at each step of a drag. Its links, those to
 * other parts as [across] reads them, are as they were.
 */
private fun Session.PartResult.standsFor(next: Document, part: Part, dragging: Boolean, across: Map<SnapLink, SnapLink>): Boolean =
    !reflected && shared == next.parametersAbove(part.id) && (dragging || atRest) && links == next.linksReadBy(part.id, across) &&
        (this.part === part || this.part.copy(name = part.name, assembly = part.assembly) == part)

/**
 * [body]'s mesh where it is another body moved rigidly ([Body.motion]), as an element moved or a file's solid placed
 * is: that body's mesh, from [sources], meshed for this evaluation, or [kept] from the last, moved. Its source is
 * meshed once however many times and wherever it is placed. Null where it is not moved, or its source has a face
 * the mesher refuses, which its own meshing names.
 */
private fun movedMeshOf(body: Body, kept: (Body) -> BodyMesh?, sources: MutableMap<Body, BodyMesh>): BodyMesh? {
    val source = body.motion?.source ?: return null
    val mesh = sources[source] ?: kept(source) ?: return null
    sources[source] = mesh
    return mesh.movedTo(body)
}

/**
 * Where [evaluated] shares its first volumes with [previous]'s evaluation ([leadSharedWith]), as an edit of a later
 * step leaves them: what [previous] found of those, carried on, and the volumes after them, which alone are meshed
 * and painted anew. So an edit of the last of many volumes costs what that one does. Null where they share none, or
 * where the palette or a mirror image changes how they are drawn.
 */
private fun carriedOn(
    evaluated: Evaluation,
    colours: Int,
    dragging: Boolean,
    previous: Session.PartResult?,
    reflected: Boolean,
): VolumesCarried? {
    if (previous == null || reflected || previous.reflected) return null
    if (previous.colours != colours) return null
    val painted = if (evaluated.materials.isEmpty() && previous.evaluation.materials.isEmpty()) {
        emptySet()
    } else {
        evaluated.materials.changedFrom(previous.evaluation.materials) ?: return null
    }
    val shared = evaluated.bodies.leadSharedWith(previous.evaluation.bodies)?.takeIf { it.count > 0 }
    return shared?.let { previous.leadOf(it.count) }?.takeIf { dragging || !it.passing }?.let { lead ->
        val changed = checkNotNull(shared).replaced + painted.filter { it in evaluated.bodies && it !in shared.after }
        val replaced = changed.associateWithTo(LinkedHashMap()) { evaluated.bodies.getValue(it) }
        val was = changed.map { previous.evaluation.bodies.getValue(it) }
        VolumesCarried(lead, shared.after, HashMap(previous.meshes.sources), replaced, was)
    }
}

/**
 * What [carriedOn] carries on: what was found of the volumes shared, [lead], those of them an edit [replaced] in their
 * places, which [was] there before, and the volumes [after] them.
 */
private class VolumesCarried(
    val lead: Session.Lead,
    val after: Map<BodyId, Volume>,
    val sources: HashMap<Body, BodyMesh>,
    val replaced: Map<BodyId, Volume>,
    val was: List<Volume>,
) {
    /** The volumes made anew here: those replaced, then those after the lead. */
    val bodies: Map<BodyId, Volume> = if (replaced.isEmpty()) after else LinkedHashMap(replaced).apply { putAll(after) }
}

/** Each volume's solid where it stands: what is meshed for it, once however it is carried into its part. */
private fun Map<BodyId, Volume>.standing(): Map<BodyId, Body> = mapValues { it.value.solid }

// This mirror image, kept where [source] is made as it was, the values above it the same, and it is coloured from [index].
private fun Session.PartResult.imageKeptFor(next: Document, source: Part, index: Int, dragging: Boolean): Session.PartResult? =
    takeIf { reflected && shared == next.parametersAbove(source.id) && (dragging || atRest) && part == source && colours == index }

/**
 * Where along the palette [part]'s colours start: from the number in its id, so a part keeps its colour as others come
 * and go before it, and a part taken away recolours none after it (PERF-60; decided 2026-11-27, see docs/decisions.md).
 * The parts of a file none was taken from or put among are coloured as by their places, P1 first. An id with no number
 * is coloured from its text.
 */
internal fun colourOf(part: PartId): Int = part.value.drop(1).toIntOrNull()?.takeIf { it > 0 }?.minus(1) ?: part.value.hashCode()
