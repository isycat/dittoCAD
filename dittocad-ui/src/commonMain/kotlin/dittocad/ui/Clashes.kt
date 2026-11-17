package dittocad.ui

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.topology.transformed
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.evaluation.Clash
import dittocad.model.evaluation.ClashAnswer
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Interference
import dittocad.viewport.Annotation
import dittocad.viewport.Rgb
import dittocad.viewport.SceneBody
import kotlin.concurrent.Volatile

/**
 * Where the document's parts, placed, take up the same space, as the last evaluation found it; none while a drag is
 * under way, nor where the document has one part. Never found here: the kernel's intersections run behind the engine
 * ([Clashing]), never on the interface thread nor in composition.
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
    clashing = search.found()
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

/**
 * Where parts clash, said on the model while the document is looked at whole: each clash of [part], or every clash
 * where it is null, the largest [CLASH_NOTES] first, its two parts and how much space they share written over the
 * middle of their overlap as the view draws it.
 */
internal fun Session.clashesShown(part: PartId?): List<Annotation> {
    if (view.inPart) return emptyList()
    val seen = (joined().placements[active] ?: Transform.IDENTITY).inverse()
    return clashes().filter { part == null || it.a == part || it.b == part }.sortedByDescending { it.volume }.take(CLASH_NOTES)
        .mapNotNull { clash ->
            clash.overlap.map { it.bounds }.reduceOrNull(Aabb::union)?.let { Annotation.Note(seen.point(it.center), clashInWords(clash)) }
        }
}

/** The clash of the two parts picked whole, said over their overlap; none where they do not clash. */
internal fun Session.pickedClashShown(): List<Annotation> =
    pickedClash()?.let { clash -> clashesShown(clash.a).filter { it is Annotation.Note && it.text == clashInWords(clash) } }.orEmpty()

/** The most clashes said on the model at once: the largest, so a model full of them is not covered in words. */
const val CLASH_NOTES = 12

/** The clashes of [part] in words, each with the other part and how much space they share. */
internal fun Session.clashesOf(part: PartId?): List<String> =
    clashes().filter { part == null || it.a == part || it.b == part }.map { clashInWords(it) }

/**
 * Where the parts clash, found once an evaluation ends, behind the engine, and meshed there ([Search]): the [clashes],
 * their [bodies] as drawn where the document has its parts, and the pairs [uncompared]. Each pair's answer is kept with
 * what it read, the two parts as made (each evaluation the same object while a part is unchanged) and where they stand:
 * a later search asks only the pairs of a part that changed or moved, and the parts' boxes that do not meet are never
 * compared.
 */
internal class Clashing private constructor(private val kept: Map<Pair<PartId, PartId>, Kept>, val uncompared: List<Uncompared>) {
    val clashes: List<Clash> = kept.values.mapNotNull { (it.answer as? ClashAnswer.Compared)?.clash }

    val bodies: List<SceneBody> = kept.values.filter { it.clashes }.flatMapIndexed { index, found ->
        found.drawn.mapIndexed { piece, drawn -> SceneBody("$CLASH$index.$piece", drawn.body, drawn.mesh, CLASH_COLOUR) }
    }

    // Whether [pairs] are the very answers kept here, and no other.
    private fun holds(pairs: Map<Pair<PartId, PartId>, Kept>): Boolean =
        pairs.size == kept.size && pairs.all { (pair, found) -> kept[pair] === found }

    /** A pair's answer with what it read, and its overlap meshed as the view draws it. */
    private class Kept(
        val made: Pair<Evaluation, Evaluation>,
        val at: Pair<Transform, Transform>,
        val answer: ClashAnswer,
        val drawn: List<SceneBody>,
    ) {
        val clashes: Boolean get() = (answer as? ClashAnswer.Compared)?.clash != null

        fun reads(parts: Pair<Evaluation, Evaluation>, placed: Pair<Transform, Transform>): Boolean =
            made.first === parts.first && made.second === parts.second && at == placed
    }

    /**
     * A search for where [document]'s parts clash, its parts made as [evaluationOf] gives them and placed as [placing]
     * says, [before] what was last found: a pair [before] answered of the same two parts as made, standing where they
     * stood, is not asked again. The others are asked one at a time ([step]), so other work is done, or the search
     * dropped ([drop]), between any two pairs and through any one. A pair's intersection may take the kernel a minute
     * where two parts touch along spline faces: each pair is first given [budget] asks of the kernel's work (pairs of
     * faces met and cells of a trace, counted), and those it does not suffice for are asked to their end only once
     * every other pair is answered.
     */
    class Search(
        document: Document,
        evaluationOf: (PartId) -> Evaluation,
        placing: JointPlacing,
        private val before: Clashing?,
        private val budget: Long = PAIR_BUDGET,
    ) {
        private val placements = placing.joined.placements
        private val made = document.parts.associate { it.id to evaluationOf(it.id) }
        private val candidates = Interference.candidates(document, { made.getValue(it).bodies.values }, placements)
        private val answers: MutableMap<Pair<PartId, PartId>, Kept> = candidates.pairs.mapNotNull { pair ->
            before?.kept?.get(pair)?.takeIf { it.reads(madeOf(pair), placedOf(pair)) }?.let { pair to it }
        }.toMap(LinkedHashMap())
        private val light = ArrayDeque(candidates.pairs.filterNot { it in answers })
        private val heavy = ArrayDeque<Pair<PartId, PartId>>()

        @Volatile
        private var wanted = true

        /** How many pairs this search has asked the kernel about, a pair asked again to its end counted again: work, counted. */
        var asked = 0
            private set

        /** Whether every pair has its answer, or the search was dropped. */
        val done: Boolean get() = !wanted || (light.isEmpty() && heavy.isEmpty())

        /** Whether the pairs left are only those their first [budget] did not suffice for: what is found so far is worth showing. */
        val settling: Boolean get() = light.isEmpty()

        /** Stops the search, the pair being asked included: a later search stands for it. */
        fun drop() {
            wanted = false
        }

        private fun madeOf(pair: Pair<PartId, PartId>) = made.getValue(pair.first) to made.getValue(pair.second)

        private fun placedOf(pair: Pair<PartId, PartId>) =
            (placements[pair.first] ?: Transform.IDENTITY) to (placements[pair.second] ?: Transform.IDENTITY)

        /** Asks the next pair: within its budget first, to its end once no pair is left unasked. */
        fun step(): Search = also {
            if (!wanted) return@also
            val bounded = light.isNotEmpty()
            val pair = light.removeFirstOrNull() ?: heavy.removeFirstOrNull() ?: return@also
            var asks = 0L
            asked++
            val answer = candidates.asked(pair) { wanted && (!bounded || ++asks <= budget) }
            when {
                !wanted -> Unit
                answer is ClashAnswer.Dropped -> heavy += pair
                else -> answers[pair] = Kept(madeOf(pair), placedOf(pair), answer, drawn(answer))
            }
        }

        private fun drawn(answer: ClashAnswer): List<SceneBody> =
            (answer as? ClashAnswer.Compared)?.clash?.overlap.orEmpty().mapNotNull { body ->
                (Tessellator(Session.CHORD_TOLERANCE).mesh(body) as? Outcome.Done)?.value?.let { mesh ->
                    SceneBody(CLASH, body, mesh, CLASH_COLOUR)
                }
            }

        /** What is found so far, the pairs still to be asked said to be so; [before] itself where nothing it found has changed. */
        fun found(): Clashing {
            val pairs = candidates.pairs.filter { it in answers }.associateWith { answers.getValue(it) }
            before?.takeIf { pairs.size == candidates.pairs.size && it.holds(pairs) }?.let { return it }
            val uncompared = candidates.pairs.mapNotNull { pair ->
                when (val answer = answers[pair]?.answer) {
                    null -> Uncompared(pair.first, pair.second, null)
                    is ClashAnswer.Refused -> Uncompared(pair.first, pair.second, answer.failure)
                    else -> null
                }
            }
            return Clashing(pairs, uncompared)
        }
    }

    private companion object {
        // The asks of the kernel's work a pair is given before the pairs after it: tens of thousands of cells, well under
        // a second, where the parts that touch along a thread's spline faces walk millions.
        const val PAIR_BUDGET = 50_000L
    }
}

internal const val CLASH = "clash:"
private val CLASH_COLOUR = Rgb(220, 80, 80)
private val CLASH_FADED = Rgb(120, 70, 70)
