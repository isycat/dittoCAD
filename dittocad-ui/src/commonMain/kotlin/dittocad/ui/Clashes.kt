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
    clashPartsHeld += search.partsHeld
    clashing = search.found()
}

/**
 * Drops the search for clashes under way, if any, for [next], which starts from what it answered: its pairs being
 * asked of parts [next] has as they were go on to their answers, which [next] takes, and the rest stop. What it asked
 * is counted.
 */
internal fun Session.dropClashSearch(next: Clashing.Search?) {
    val search = clashSearch ?: return
    clashSearch = null
    search.drop(next)
    clashPairsAsked += search.asked
    clashPartsHeld += search.partsHeld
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
internal fun Session.clashInWords(clash: Clash): String = "${document.part(clash.a).name} and ${document.part(clash.b).name} overlap" +
    if (clash.volume.isNaN()) "" else " by ${Units.shown.volume(clash.volume)}"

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
    val clashes: List<Clash> = kept.mapNotNull { (pair, kept) ->
        when (val answer = kept.answer) {
            is ClashAnswer.Compared -> answer.clash
            // Surely a clash, how much not yet measured: said to overlap, its volume and overlap to come.
            ClashAnswer.Overlapping -> Clash(pair.first, pair.second, Double.NaN, emptyList(), Double.NaN)
            else -> null
        }
    }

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
     * says, [before] what was last found, or [previous] the search it was dropped for ([drop]): a pair answered of the
     * same two parts as made, standing where they stood, is not asked again, nor given its budget again where that did
     * not suffice, and one [previous] was asking goes on to its answer, taken here. On the RC buggy the search began
     * again each time a part's fillets were found as it opened, 95 times, the pairs it was asking lost each time. The others are asked one at a time ([step]), so other work is done, or the search
     * dropped ([drop]), between any two pairs and through any one. A pair's intersection may take the kernel a minute
     * where two parts touch along spline faces: each pair is first given [budget] asks of the kernel's work (pairs of
     * faces met and cells of a trace, counted), and those it does not suffice for are asked to their end only once
     * every other pair is answered. Up to [width] pairs are asked side by side, each by a worker of its own with its
     * own copies of the parts' bodies ([Interference.Candidates.workers]), [onOwnThreads] on a thread each, else one
     * after another; and on their own threads, a pair over its budget has the traces of its intersection shared out
     * among [split] pieces ([alongside]), as many as pairs are asked side by side: every answer is the one asked alone would give.
     * [evaluationOf] must give the same evaluation of a part each time, on any thread. Where it gives them from
     * [madeFrom], an edit ([dittocad.model.evaluation.EditedMap]) of the map [before]'s search read, only the parts that edit
     * changed are boxed again.
     */
    class Search(
        document: Document,
        evaluationOf: (PartId) -> Evaluation,
        placing: JointPlacing,
        private val before: Clashing?,
        private val budget: Long = PAIR_BUDGET,
        private val meshOf: (PartId, Body) -> BodyMesh? = { _, _ -> null },
        meshTolerance: Double = 0.0,
        private val width: Int = 1,
        private val onOwnThreads: Boolean = false,
        private val split: Int = width,
        private val madeFrom: Map<PartId, *>? = null,
        @Volatile private var previous: Search? = null,
    ) {
        private val placements = placing.joined.placements

        // Each part's evaluation as [evaluationOf] gives it, asked for only of the parts looked at: never a map of every
        // part, made for each search (PERF-28).
        private val made = evaluationOf

        // The document's overlap warning threshold as written: a pair answered under another is asked again.
        private val threshold = document.overlapThreshold

        /**
         * The pairs of parts whose boxes meet, with what [before] answered of them, found by the first [step]: behind
         * the engine, never on the window's thread, where the RC buggy's took a gigabyte as its result came in.
         */
        private class Asking(
            val from: Clashing?,
            val candidates: Interference.Candidates,
            val answers: MutableMap<Pair<PartId, PartId>, Kept>,
        ) {
            val light = ArrayDeque(candidates.pairs.filterNot { it in answers })

            // A pair over its budget before is asked to its end once the others are answered, never given it again.
            val heavy = ArrayDeque(candidates.pairs.filter { answers[it]?.answer == ClashAnswer.Dropped })

            // The pairs surely clashing, how much still to be measured: once every pair has its answer.
            val measure = ArrayDeque(candidates.pairs.filter { answers[it]?.answer == ClashAnswer.Overlapping })

            // How many pairs left to ask each part is in: at none, what was placed of it is let go.
            val pending = HashMap<PartId, Int>().also { counts ->
                (light + heavy + measure).forEach { (a, b) -> listOf(a, b).forEach { counts[it] = (counts[it] ?: 0) + 1 } }
            }

            // The parts no pair left reads, in the order they came to it, and how far each worker has let go of them.
            val gone = ArrayList<PartId>()
            val letGo = HashMap<Int, Int>()
        }

        private val pairsFound = lazy {
            // What the search dropped for this one answered, the pairs it was still asking included: let go of then.
            val from = previous?.settled() ?: before
            previous = null
            val candidates = Interference.candidates(
                document,
                { made(it).bodies.values },
                placements,
                meshOf,
                overlapThresholdOf(document),
                meshTolerance,
                made,
                from?.boxes,
                madeFrom,
            )
            val answers = candidates.pairs.mapNotNull { pair ->
                from?.kept?.get(pair)?.takeIf { it.reads(madeOf(pair), placedOf(pair), threshold) }?.let { pair to it }
            }.toMap(LinkedHashMap())
            Asking(from, candidates, answers)
        }
        private val asking: Asking by pairsFound

        /** Whether its pairs are found: by its first [step], or by what asks after them first. */
        internal val begun: Boolean get() = pairsFound.isInitialized()

        private val candidates get() = asking.candidates
        private val answers get() = asking.answers
        private val light get() = asking.light
        private val heavy get() = asking.heavy
        private val measure get() = asking.measure

        /** How many pairs of bodies this search intersected exactly, and how many its meshes found apart: work, counted. */
        val exact: Int get() = candidates.exact
        val apart: Int get() = candidates.apart

        /** How many bodies this search placed where their parts stand, a copy for each worker that asked of its part: work, counted. */
        val bodiesPlaced: Int get() = candidates.bodiesPlaced

        /** How many bodies the workers hold placed now, each those of the pair it asked last ([Interference.Candidates.bodiesHeld]). */
        val bodiesHeld: Int get() = candidates.bodiesHeld

        /** How many pairs of parts whose boxes meet there are to ask. */
        val pairs: Int get() = candidates.pairs.size

        /** How many of the [pairs] are still to be answered or being answered, as far as told: none before they are found. */
        val left: Int get() = if (begun) light.size + heavy.size + measure.size + inFlight.size else 0

        @Volatile
        private var wanted = true

        // The search this one was dropped for: the pairs it reads as they were here are asked on to their answers.
        @Volatile
        private var keeping: Search? = null

        /** How many answers, pairs and parts were gone over to take in the answers: work, counted. */
        internal var goneOver = 0L
            private set

        /** How many parts this search held against the others' boxes to find its pairs ([PartBoxes.partsHeld]): work, counted. */
        internal val partsHeld: Int get() = if (begun) candidates.boxes.partsHeld else 0

        /**
         * How many bodies of the parts its pairs left to ask read have no mesh yet, each intersected exactly with every
         * body its box meets: found from those parts alone, never from every part, and none before its pairs are found.
         */
        internal fun unmeshed(): Int = if (!begun) {
            0
        } else {
            asking.pending.keys.sumOf { part ->
                partsTallied++
                made(part).bodies.values.count { meshOf(part, it) == null }
            }
        }

        /** How many parts were gone over to tell how many bodies have no mesh yet ([unmeshed]): work, counted. */
        internal var partsTallied = 0
            private set

        /** How many pairs this search has asked the kernel about, a pair asked again to its end counted again: work, counted. */
        var asked = 0
            private set

        /** Whether every pair has its answer, or the search was dropped. */
        val done: Boolean get() = !wanted || (light.isEmpty() && heavy.isEmpty() && measure.isEmpty() && inFlight.isEmpty())

        /** Whether the pairs left are only those their first [budget] did not suffice for: what is found so far is worth showing. */
        val settling: Boolean get() = light.isEmpty() && inFlight.values.none { it.second == LIGHT }

        /**
         * Stops the search for [next], or for none: a later search stands for it. The pairs being asked go on to their
         * answers only where [next] reads them as they were here, the same two parts as made, standing where they stood.
         */
        fun drop(next: Search? = null) {
            keeping = next
            wanted = false
        }

        // Whether [pair], being asked, is still wanted: by this search, or the one it was dropped for.
        private fun going(pair: Pair<PartId, PartId>): Boolean =
            wanted || keeping?.reads(pair, madeOf(pair), placedOf(pair), threshold) == true

        // Whether this search reads [pair] as [parts] made, [placed], under [over]: a pair asked there answers here.
        private fun reads(
            pair: Pair<PartId, PartId>,
            parts: Pair<Evaluation, Evaluation>,
            placed: Pair<Transform, Transform>,
            over: String,
        ) = made(pair.first) === parts.first && made(pair.second) === parts.second && placedOf(pair) == placed && threshold == over

        /**
         * What this search answered, dropped, once the pairs it was still asking have their answers: asked by the search
         * it was dropped for, at its first step, on the thread its steps ran on, so no step of this one runs meanwhile.
         */
        private fun settled(): Clashing? {
            if (!begun) return previous?.settled() ?: before
            while (inFlight.isNotEmpty()) taken(started.next())
            return soFar()
        }

        private fun madeOf(pair: Pair<PartId, PartId>) = made(pair.first) to made(pair.second)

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
                val stage = nextStage() ?: break
                val pair = queueOf(stage).removeFirstOrNull() ?: break
                start((0 until width).first { it !in inFlight }, pair, stage)
            }
            if (inFlight.isEmpty()) return@also
            val worker = taken(started.next())
            if (!wanted) return@also
            // Only the worker just done lets go of what it holds of the parts no pair left reads: the others are still
            // asking on theirs, and let go of them once done.
            val from = asking.letGo[worker] ?: 0
            val gone = asking.gone.subList(from, asking.gone.size)
            goneOver += gone.size
            candidates.letGo(worker, gone)
            asking.letGo[worker] = asking.gone.size
        }

        /**
         * Which pairs to ask next: within their budget first; over it once no pair within its own is left or being asked;
         * a clash's measure once every pair has its answer. Null while the pairs over their budget wait.
         */
        private fun nextStage(): Int? = when {
            light.isNotEmpty() -> LIGHT
            inFlight.values.any { it.second == LIGHT } -> null
            heavy.isNotEmpty() -> HEAVY
            else -> MEASURE
        }

        private fun queueOf(stage: Int): ArrayDeque<Pair<PartId, PartId>> = when (stage) {
            LIGHT -> light
            HEAVY -> heavy
            else -> measure
        }

        /** Starts the [worker]-th asking [pair], of [stage]'s pairs. */
        private fun start(worker: Int, pair: Pair<PartId, PartId>, stage: Int) {
            val bounded = stage == LIGHT
            inFlight[worker] = pair to stage
            asked++
            var asks = 0L
            // A pair over its budget is the one all wait for at the end: its traces are shared out, each piece on its own
            // copies. One within its budget counts its asks one after another.
            val pieces = if (bounded || !onOwnThreads) Tasks.ONE_BY_ONE else alongsides.getOrPut(worker) { alongside(worker, split) }
            // Whether they clash first, from their meshes where those show it surely; how much once every pair is answered.
            val settling = stage != MEASURE
            started.start(worker) {
                candidates.asked(pair, worker, pieces, settling) { going(pair) && (!bounded || ++asks <= budget) }
            }
        }

        /**
         * Takes [came], a worker's answer, and gives the worker: an answer had is kept, dropped or not; a pair its budget
         * did not suffice for is asked to its end later, and said so to a search after, which gives it the budget no more.
         */
        private fun taken(came: Pair<Int, ClashAnswer>): Int {
            val (worker, answer) = came
            val (pair, stage) = checkNotNull(inFlight.remove(worker))
            val bounded = stage == LIGHT
            // Stopped, not over its budget: what was asked is let go.
            if (answer == ClashAnswer.Dropped && (!bounded || !going(pair))) return worker
            if (answer == ClashAnswer.Dropped && wanted) heavy += pair
            if (answer == ClashAnswer.Overlapping && wanted) measure += pair
            answers[pair] = Kept(madeOf(pair), placedOf(pair), threshold, answer, drawn(answer))
            goneOver++
            if (answer != ClashAnswer.Dropped && answer != ClashAnswer.Overlapping) ended(pair)
            if (((answer as? ClashAnswer.Compared)?.clash != null && stage != MEASURE) || answer == ClashAnswer.Overlapping) clashesFound++
            return worker
        }

        // [pair] answered for good: a part no pair left reads has what was placed of it once for every worker let go.
        private fun ended(pair: Pair<PartId, PartId>) {
            for (part in listOf(pair.first, pair.second)) {
                val left = (asking.pending[part] ?: continue) - 1
                asking.pending[part] = left
                if (left > 0) continue
                asking.gone += part
                candidates.letGo(part)
                goneOver++
            }
        }

        // The pairs being asked, by the worker asking each, with whether within its budget; and how their answers come.
        private val inFlight = HashMap<Int, Pair<Pair<PartId, PartId>, Int>>()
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

        /** What is found so far, the pairs still to be asked said to be so; what it began from itself where nothing it found has changed. */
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
        fun soFar(): Clashing? = if (begun) foundOf(answers) else previous?.soFar() ?: before

        /** How many times what is found was made from every pair's answer: work, counted. */
        internal var looked = 0
            private set

        private fun foundOf(answers: Map<Pair<PartId, PartId>, Kept>): Clashing {
            looked++
            val pairs = candidates.pairs.filter { it in answers }.associateWith { answers.getValue(it) }
            asking.from?.takeIf { pairs.size == candidates.pairs.size && it.holds(pairs) }?.let { return it }
            val uncompared = candidates.pairs.mapNotNull { pair ->
                when (val answer = answers[pair]?.answer) {
                    null, ClashAnswer.Dropped -> Uncompared(pair.first, pair.second, null)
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

        // Which pairs a pair being asked is of: within its first budget, over it, or a clash being measured.
        const val LIGHT = 0
        const val HEAVY = 1
        const val MEASURE = 2
    }
}

internal const val CLASH = "clash:"

// An overlap is a warning, drawn in the warning colour, never a failure's red (owner report 618).
internal val CLASH_COLOUR = WarningColour.toRgb()
