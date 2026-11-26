package dittocad.ui

import dittocad.kernel.Tasks
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Transform
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.mesh.onto
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import dittocad.kernel.topology.unsearched
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.evaluation.Clash
import dittocad.model.evaluation.ClashAnswer
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Interference
import dittocad.model.evaluation.PartBoxes
import dittocad.model.evaluation.overlapThresholdOf
import dittocad.viewport.Rgb
import dittocad.viewport.SceneBody
import kotlin.concurrent.Volatile

/**
 * Where the document's parts, placed, take up the same space, as the last evaluation found it, but for the parts whose
 * overlaps are ignored ([ignoresOverlaps]); none while a drag is under way, nor where the document has one part. Never
 * found here: the kernel's intersections run behind the engine ([Clashing]), never on the interface thread nor in
 * composition. Each is a warning ([warnings]), never written on the model (owner report 573).
 */
internal fun Session.clashes(): List<Clash> = if (gesturing ||
    document.parts.size < 2
) {
    emptyList()
} else {
    // As last found, of the parts the document still has: a search finds them for a document a part since deleted
    // was in, until the next one ends.
    val parts = document.partsById
    clashing?.clashes.orEmpty().filter { it.a in parts && it.b in parts }.filterNot { ignoresOverlaps(it.a) || ignoresOverlaps(it.b) }
}

/**
 * Where the two parts of the overlap picked clash, a warning or one no thicker than the threshold, as the view draws it
 * from the part being edited: see-through, in the colour of a cut, and only while its two parts are picked whole; no
 * other clash is drawn (owner report 573).
 */
internal fun Session.clashBodies(): List<SceneBody> {
    if (gesturing || document.parts.size < 2) return emptyList()
    val clash = pickedClash() ?: return emptyList()
    val picked = clashing?.let { it.clashes + it.thinner }.orEmpty().indexOf(clash).takeIf { it >= 0 } ?: return emptyList()
    val seen = viewFrame().inverse()
    return clashing?.overlapOf(clash).orEmpty().mapIndexed { piece, drawn ->
        SceneBody("$CLASH$picked.$piece", drawn.body, drawn.mesh, drawn.color)
    }
        .map { shown ->
            if (seen == Transform.IDENTITY) {
                shown
            } else {
                shown.body.transformed(seen).let { body ->
                    SceneBody(shown.id, body, shown.mesh.movedTo(body, shown.body, seen), shown.color)
                }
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
    clashPairsAsked += search.asked
    clashing = search.found()
}

/**
 * Drops the search for clashes under way, if any, and gives what the next starts from: what it had answered, so the
 * pairs of parts that did not change are not asked again; else the clashes last found.
 */
internal fun Session.dropClashSearch(): Clashing? = clashSearch.let { search ->
    clashSearch = null
    search?.drop()
    search?.soFar() ?: clashing
}

/** Whether the body [body] of the scene is where parts clash, drawn and never picked. */
fun clashing(body: String): Boolean = body.startsWith(CLASH)

/** The overlap between the two parts picked whole, a warning or one no thicker than the threshold; null where none. */
internal fun Session.pickedClash(): Clash? = partsToJoin()?.let { (a, b) ->
    (clashes() + thinnerOverlaps()).firstOrNull { setOf(it.a, it.b) == setOf(a, b) }
}

/** Picks the two parts of [clash] whole, so its overlap is drawn, and frames them. */
internal fun Session.showClash(clash: Clash) {
    view.select(Selection.Rows(listOf(Selection.Part(clash.a), Selection.Part(clash.b))))
    view.frameSelection()
}

/** [clash] in words: its two parts and how much space they share. */
internal fun Session.clashInWords(clash: Clash): String =
    "${document.part(clash.a).name} and ${document.part(clash.b).name} overlap by ${Units.shown.volume(clash.volume)}"

/** The clashes of [part] in words, each with the other part and how much space they share. */
internal fun Session.clashesOf(part: PartId?): List<String> =
    clashes().filter { part == null || it.a == part || it.b == part }.map { clashInWords(it) }

/**
 * Where the parts clash, found once an evaluation ends, behind the engine, and meshed there ([Search]): the [clashes],
 * each one's overlap as drawn ([overlapOf]), and the pairs [uncompared]. Each pair's answer is kept with
 * what it read, the two parts as made (each evaluation the same object while a part is unchanged) and where they stand:
 * a later search asks only the pairs of a part that changed or moved, and the parts' boxes that do not meet are never
 * compared.
 */
internal class Clashing private constructor(
    private val kept: Map<Pair<PartId, PartId>, Kept>,
    val uncompared: List<Uncompared>,
    // The parts' boxes the pairs were found by: a later search holds only the parts made anew or moved against them.
    private val boxes: PartBoxes,
) {
    val clashes: List<Clash> = kept.values.mapNotNull { (it.answer as? ClashAnswer.Compared)?.clash }

    /** Where parts overlap no thicker than the document's overlap warning threshold: not warned of, but counted. */
    val thinner: List<Clash> = kept.values.mapNotNull { (it.answer as? ClashAnswer.Compared)?.thinner }

    /**
     * [clash]'s overlap meshed, as the search drew it: the very same list while its pair's answer stands, however many
     * searches since, so what the view draws of it is made again only where it changed.
     */
    fun overlapOf(clash: Clash): List<SceneBody> = kept.values.firstOrNull { kept ->
        (kept.answer as? ClashAnswer.Compared)?.let { it.clash == clash || it.thinner == clash } == true
    }?.drawn.orEmpty()

    // Whether [pairs] are the very answers kept here, and no other.
    private fun holds(pairs: Map<Pair<PartId, PartId>, Kept>): Boolean =
        pairs.size == kept.size && pairs.all { (pair, found) -> kept[pair] === found }

    /** A pair's answer with what it read, and its overlap meshed as the view draws it. */
    private class Kept(
        val made: Pair<Evaluation, Evaluation>,
        val at: Pair<Transform, Transform>,
        val threshold: String,
        val answer: ClashAnswer,
        val drawn: List<SceneBody>,
    ) {
        fun reads(parts: Pair<Evaluation, Evaluation>, placed: Pair<Transform, Transform>, over: String): Boolean =
            made.first === parts.first && made.second === parts.second && at == placed && threshold == over
    }

    /**
     * A search for where [document]'s parts clash, its parts made as [evaluationOf] gives them and placed as [placing]
     * says, [before] what was last found: a pair [before] answered of the same two parts as made, standing where they
     * stood, is not asked again. The others are asked one at a time ([step]), so other work is done, or the search
     * dropped ([drop]), between any two pairs and through any one. A pair's intersection may take the kernel a minute
     * where two parts touch along spline faces: each pair is first given [budget] asks of the kernel's work (pairs of
     * faces met and cells of a trace, counted), and those it does not suffice for are asked to their end only once
     * every other pair is answered. Up to [width] pairs are asked side by side, each by a worker of its own with its
     * own copies of the parts' bodies ([Interference.Candidates.workers]), [onOwnThreads] on a thread each, else one
     * after another; and on their own threads, a pair over its budget has the traces of its intersection shared out
     * among [split] pieces ([alongside]), as many as pairs are asked side by side: every answer is the one asked alone would give.
     */
    class Search(
        document: Document,
        evaluationOf: (PartId) -> Evaluation,
        placing: JointPlacing,
        private val before: Clashing?,
        private val budget: Long = PAIR_BUDGET,
        meshOf: (PartId, Body) -> BodyMesh? = { _, _ -> null },
        meshTolerance: Double = 0.0,
        private val width: Int = 1,
        private val onOwnThreads: Boolean = false,
        private val split: Int = width,
    ) {
        private val placements = placing.joined.placements
        private val made = document.parts.associate { it.id to evaluationOf(it.id) }

        // The document's overlap warning threshold as written: a pair answered under another is asked again.
        private val threshold = document.overlapThreshold

        /**
         * The pairs of parts whose boxes meet, with what [before] answered of them, found by the first [step]: behind
         * the engine, never on the window's thread, where the RC buggy's took a gigabyte as its result came in.
         */
        private class Asking(val candidates: Interference.Candidates, val answers: MutableMap<Pair<PartId, PartId>, Kept>) {
            val light = ArrayDeque(candidates.pairs.filterNot { it in answers })
            val heavy = ArrayDeque<Pair<PartId, PartId>>()
        }

        private val pairsFound = lazy {
            val candidates = Interference.candidates(
                document,
                { made.getValue(it).bodies.values },
                placements,
                meshOf,
                overlapThresholdOf(document),
                meshTolerance,
                made::getValue,
                before?.boxes,
            )
            val answers = candidates.pairs.mapNotNull { pair ->
                before?.kept?.get(pair)?.takeIf { it.reads(madeOf(pair), placedOf(pair), threshold) }?.let { pair to it }
            }.toMap(LinkedHashMap())
            Asking(candidates, answers).also { published = LinkedHashMap(answers) }
        }
        private val asking: Asking by pairsFound

        /** Whether its pairs are found: by its first [step], or by what asks after them first. */
        internal val begun: Boolean get() = pairsFound.isInitialized()

        private val candidates get() = asking.candidates
        private val answers get() = asking.answers
        private val light get() = asking.light
        private val heavy get() = asking.heavy

        /** How many pairs of bodies this search intersected exactly, and how many its meshes found apart: work, counted. */
        val exact: Int get() = candidates.exact
        val apart: Int get() = candidates.apart

        /** How many bodies this search placed where their parts stand, a copy for each worker that asked of its part: work, counted. */
        val bodiesPlaced: Int get() = candidates.bodiesPlaced

        /** How many pairs of parts whose boxes meet there are to ask. */
        val pairs: Int get() = candidates.pairs.size

        /** How many of the [pairs] are still to be answered or being answered, as far as told: none before they are found. */
        val left: Int get() = if (begun) light.size + heavy.size + inFlight.size else 0

        // The answers so far, published whole after each: a search dropped for a later one hands them on ([soFar]) from
        // the thread that drops it, while a step behind the engine may still be finishing. Null till the pairs are found.
        @Volatile
        private var published: Map<Pair<PartId, PartId>, Kept>? = null

        @Volatile
        private var wanted = true

        /** How many pairs this search has asked the kernel about, a pair asked again to its end counted again: work, counted. */
        var asked = 0
            private set

        /** Whether every pair has its answer, or the search was dropped. */
        val done: Boolean get() = !wanted || (light.isEmpty() && heavy.isEmpty() && inFlight.isEmpty())

        /** Whether the pairs left are only those their first [budget] did not suffice for: what is found so far is worth showing. */
        val settling: Boolean get() = light.isEmpty() && inFlight.values.none { it.second }

        /** Stops the search, the pair being asked included: a later search stands for it. */
        fun drop() {
            wanted = false
        }

        private fun madeOf(pair: Pair<PartId, PartId>) = made.getValue(pair.first) to made.getValue(pair.second)

        private fun placedOf(pair: Pair<PartId, PartId>) =
            (placements[pair.first] ?: Transform.IDENTITY) to (placements[pair.second] ?: Transform.IDENTITY)

        /**
         * Asks pairs until the next answer comes: up to [width] of them side by side, a worker of its own each, and a
         * worker free again given the next pair at once. Pairs within their budget come first; those over it are asked
         * to their end only once every other pair is answered.
         */
        fun step(): Search = also {
            if (!wanted) return@also
            candidates.workers(width)
            while (inFlight.size < width) {
                val bounded = light.isNotEmpty()
                // A pair over its budget waits for every pair within its own, those still being asked among them.
                val pair = (if (bounded) light else heavy.takeIf { inFlight.values.none { it.second } })?.removeFirstOrNull() ?: break
                val worker = (0 until width).first { it !in inFlight }
                inFlight[worker] = pair to bounded
                asked++
                var asks = 0L
                // A pair over its budget is the one all wait for at the end: its traces are shared out, each piece on
                // its own copies. One within its budget counts its asks one after another.
                val pieces = if (bounded || !onOwnThreads) Tasks.ONE_BY_ONE else alongsides.getOrPut(worker) { alongside(worker, split) }
                started.start(worker) { candidates.asked(pair, worker, pieces) { wanted && (!bounded || ++asks <= budget) } }
            }
            if (inFlight.isEmpty()) return@also
            val (worker, answer) = started.next()
            val pair = checkNotNull(inFlight.remove(worker)).first
            when {
                !wanted -> Unit
                answer is ClashAnswer.Dropped -> heavy += pair
                else -> {
                    answers[pair] = Kept(madeOf(pair), placedOf(pair), threshold, answer, drawn(answer))
                    published = LinkedHashMap(answers)
                    if ((answer as? ClashAnswer.Compared)?.clash != null) clashesFound++
                }
            }
            // Only the worker just done lets go of what it holds: the others are still asking on theirs.
            val needed = (light + heavy + inFlight.values.map { it.first }).flatMapTo(HashSet()) { listOf(it.first, it.second) }
            candidates.keepOnly(worker, needed)
        }

        // The pairs being asked, by the worker asking each, with whether within its budget; and how their answers come.
        private val inFlight = HashMap<Int, Pair<Pair<PartId, PartId>, Boolean>>()
        private val started = Started<ClashAnswer>(aside = width > 1 && onOwnThreads)
        private val alongsides = HashMap<Int, Tasks>()

        private fun drawn(answer: ClashAnswer): List<SceneBody> {
            val compared = answer as? ClashAnswer.Compared ?: return emptyList()
            // Each overlap meshed on a copy of itself: what meshing searched and kept on its surfaces is let go with the
            // copy, and the overlap kept for as long as its pair's answer stands holds nothing of it.
            return listOfNotNull(compared.clash, compared.thinner).flatMap { it.overlap }.mapNotNull { body ->
                val meshed = body.unsearched()
                (Tessellator(Session.CHORD_TOLERANCE).mesh(meshed) as? Outcome.Done)?.value?.let { mesh ->
                    SceneBody(CLASH, body, mesh.onto(body, meshed), CLASH_COLOUR)
                }
            }
        }

        /** What is found so far, the pairs still to be asked said to be so; [before] itself where nothing it found has changed. */
        fun found(): Clashing = foundOf(answers)

        /**
         * What to show now, [shown] being what is shown: what is found, where its clashes differ from those shown or all
         * is asked; else null, and nothing is drawn anew. A clash shows as soon as it is found, never only once every
         * pair has been asked once: on the RC buggy that was most of a minute after opening.
         */
        fun toShow(shown: Clashing?): Clashing? {
            // Nothing found to show since [shown] was last looked at: an answer with no clash changes no clash shown, and
            // all that is found is not made anew for each pair asked, every pair's answer looked over each time (the RC
            // buggy's, on the window's thread, after each of its pairs).
            if (!done && shown === comparedWith && clashesFound == comparedAt) return null
            return found().takeIf { done || it.clashes != shown?.clashes }.also {
                comparedWith = it ?: shown
                comparedAt = clashesFound
            }
        }

        // How many clashes the pairs asked have found, and what was shown and how many were found when it was last looked at.
        @Volatile
        private var clashesFound = 0
        private var comparedWith: Clashing? = null
        private var comparedAt = -1

        /**
         * [found], asked from any thread, as the last answer left it: what a later search starts from, so a pair this one
         * answered before it was dropped is not asked again. An edit made while the search ran once dropped every pair
         * answered since the clashes were last shown, and steady edits kept the search from ever finishing. Before its
         * pairs are found, what it began from.
         */
        fun soFar(): Clashing? = published?.let(::foundOf) ?: before

        /** How many times what is found was made from every pair's answer: work, counted. */
        internal var looked = 0
            private set

        private fun foundOf(answers: Map<Pair<PartId, PartId>, Kept>): Clashing {
            looked++
            val pairs = candidates.pairs.filter { it in answers }.associateWith { answers.getValue(it) }
            before?.takeIf { pairs.size == candidates.pairs.size && it.holds(pairs) }?.let { return it }
            val uncompared = candidates.pairs.mapNotNull { pair ->
                when (val answer = answers[pair]?.answer) {
                    null -> Uncompared(pair.first, pair.second, null)
                    is ClashAnswer.Refused -> Uncompared(pair.first, pair.second, answer.failure)
                    else -> null
                }
            }
            return Clashing(pairs, uncompared, candidates.boxes)
        }
    }

    private companion object {
        // The asks of the kernel's work a pair is given before the pairs after it: pairs of faces met, cells of a trace and
        // nearest points searched for, a few microseconds each, under a second in all, where the parts that touch along a
        // thread's spline faces ask millions.
        const val PAIR_BUDGET = 50_000L
    }
}

internal const val CLASH = "clash:"

// An overlap is a warning, drawn in the warning colour, never a failure's red (owner report 618).
internal val CLASH_COLOUR = WarningColour.toRgb()
