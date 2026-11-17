package dittocad.ui

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Transform
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.topology.transformed
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.evaluation.Clash
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Interference
import dittocad.viewport.Rgb
import dittocad.viewport.SceneBody

/**
 * Where the document's parts, placed, take up the same space, as the last evaluation found it; none while a drag is
 * under way, nor where the document has one part. Never found here: the kernel's intersections run on the evaluation's
 * beside the engine ([Clashing]), never on the interface thread nor in composition.
 */
internal fun Session.clashes(): List<Clash> = if (gesturing || document.parts.size < 2) emptyList() else clashing?.clashes.orEmpty()

/** Where parts clash, as the view draws it from the part being edited: see-through, in the colour of a cut, faded where two other parts picked whole clash. */
internal fun Session.clashBodies(): List<SceneBody> {
    if (gesturing || document.parts.size < 2) return emptyList()
    val seen = (joined().placements[active] ?: Transform.IDENTITY).inverse()
    val picked = pickedClash()?.let { clashes().indexOf(it) }
    return clashing?.bodies.orEmpty().map { found ->
        val index = found.id.removePrefix(CLASH).substringBefore('.').toIntOrNull()
        val shown = if (picked == null || index == picked) found else SceneBody(found.id, found.body, found.mesh, CLASH_FADED)
        if (seen == Transform.IDENTITY) {
            shown
        } else {
            shown.body.transformed(seen).let { body -> SceneBody(shown.id, body, shown.mesh.movedTo(body, shown.body, seen), shown.color) }
        }
    }
}

/**
 * Finishes here the search for clashes the last evaluation left, where nothing runs beside the engine to do it
 * ([Evaluations.hasBesides]): as a test asks for the clashes it checks.
 */
internal fun Session.searchClashes() {
    val search = clashSearch ?: return
    while (!search.done) search.step()
    clashSearch = null
    clashing = search.finished()
}

/** Whether the body [body] of the scene is where parts clash, drawn and never picked. */
internal fun clashing(body: String): Boolean = body.startsWith(CLASH)

/** The clash between the two parts picked whole, where they clash; null else. */
internal fun Session.pickedClash(): Clash? = partsToJoin()?.let { (a, b) -> clashes().firstOrNull { setOf(it.a, it.b) == setOf(a, b) } }

/** Picks the two parts of [clash] whole, so it is drawn alone in full and they say how much they overlap. */
internal fun Session.showClash(clash: Clash) = view.select(Selection.Rows(listOf(Selection.Part(clash.a), Selection.Part(clash.b))))

/** [clash] in words: its two parts and how much space they share. */
internal fun Session.clashInWords(clash: Clash): String =
    "${document.part(clash.a).name} and ${document.part(clash.b).name} overlap by ${Units.written.length(clash.volume)}\u00b3"

/** The clashes of [part] in words, each with the other part and how much space they share. */
internal fun Session.clashesOf(part: PartId?): List<String> =
    clashes().filter { part == null || it.a == part || it.b == part }.map { clashInWords(it) }

/**
 * Where the parts, placed as [placements] says, clash, found once an evaluation ends, beside the engine, and meshed there
 * ([Search]): the [clashes] and their [bodies] as drawn where the document has its parts. Found again only where a
 * placing or a part as made changed (each part's evaluation the same object while it is); the parts' boxes that do not
 * meet are not compared.
 */
internal class Clashing private constructor(
    private val placements: Map<PartId, Transform>,
    private val made: List<Evaluation>,
    val clashes: List<Clash>,
    val bodies: List<SceneBody>,
) {
    /** Whether this was found for [now] placed as [at], each part's evaluation the very same object. */
    fun reads(at: Map<PartId, Transform>, now: List<Evaluation>): Boolean =
        placements == at && made.size == now.size && made.zip(now).all { (was, then) -> was === then }

    /**
     * A search for where [document]'s parts clash, its parts made as [evaluationOf] gives them and placed as [placing]
     * says: one pair of parts whose boxes meet at a time ([step]), so the search can be dropped, or other work done,
     * between any two pairs, then [finished]. A pair's intersection may take the kernel seconds where two parts touch.
     */
    class Search(document: Document, evaluationOf: (PartId) -> Evaluation, placing: JointPlacing) {
        private val placements = placing.joined.placements
        private val made = document.parts.map { evaluationOf(it.id) }
        private val candidates = Interference.candidates(document, { evaluationOf(it).bodies.values }, placements)
        private val found = ArrayList<Clash>()
        private var next = 0

        /** Whether every pair has been asked. */
        val done: Boolean get() = next >= candidates.pairs.size

        /** Whether [found], a search's result, holds for what this search would ask: nothing it read has changed. */
        fun answeredBy(found: Clashing?): Boolean = found?.reads(placements, made) == true

        /** Asks the next pair. */
        fun step(): Search = also { candidates.clashOf(candidates.pairs[next++])?.let(found::add) }

        /** The clashes found, each overlap meshed as the view draws it. */
        fun finished(): Clashing {
            val bodies = found.flatMapIndexed { index, clash ->
                clash.overlap.mapIndexedNotNull { piece, body ->
                    (Tessellator(Session.CHORD_TOLERANCE).mesh(body) as? Outcome.Done)?.value?.let { mesh ->
                        SceneBody("$CLASH$index.$piece", body, mesh, CLASH_COLOUR)
                    }
                }
            }
            return Clashing(placements, made, found.toList(), bodies)
        }
    }
}

internal const val CLASH = "clash:"
private val CLASH_COLOUR = Rgb(220, 80, 80)
private val CLASH_FADED = Rgb(120, 70, 70)
