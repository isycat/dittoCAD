// It makes the bodies drawn of collisions of solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.Tasks
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Transform
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.onto
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.unsearched
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.evaluation.Collision
import dittocad.model.evaluation.CollisionAnswer
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Interference
import dittocad.model.evaluation.PartBoxes
import dittocad.model.evaluation.PartPairs
import dittocad.model.evaluation.changedFrom
import dittocad.model.evaluation.overlapThresholdOf
import dittocad.viewport.InPart
import dittocad.viewport.Rgb
import dittocad.viewport.SceneBody
import kotlin.concurrent.Volatile

/**
 * Where the document's parts, placed, take up the same space, as the last evaluation found it, but for the parts whose
 * overlaps are ignored ([ignoresOverlaps]); none while a drag is under way, nor where the document has one part. Never
 * found here: the kernel's intersections run behind the engine ([Colliding]), never on the interface thread nor in
 * composition. Each is a warning ([warnings]), never written on the model (regression case 573).
 */
internal fun Session.collisions(): List<Collision> = if (gesturing ||
    document.parts.size < 2
) {
    emptyList()
} else {
    // As last found, of the parts the document still has: a search finds them for a document a part since deleted
    // was in, until the next one ends.
    val parts = document.partsById
    colliding?.collisions.orEmpty().filter { it.a in parts && it.b in parts }.filterNot { ignoresOverlaps(it.a) || ignoresOverlaps(it.b) }
}

/**
 * The parts of [document] the collision search leaves out, by their own switch, their source's or an assembly's they are
 * in ([searchIgnores]), never boxed, meshed or intersected (owner, 2026-12-01). Found from [before] for the parts an edit
 * changed alone: what the rest of the document holds costs an edit nothing (change isolation), where taking the parts
 * left out out of the document's list went over every part at each edit. [moved] where a part no edit changed is left
 * out or put back, as an assembly's switch or a source's does: every part's box is looked at again then.
 */
internal class SearchSkips private constructor(private val document: Document, val skipped: Set<PartId>, val moved: Boolean) {
    /** Whether the search looks at [part]. */
    fun searches(part: PartId): Boolean = part !in skipped

    /** How many parts the search looks at. */
    val searched: Int get() = document.parts.size - skipped.size

    companion object {
        /** The parts of [document] left out, found from [before] where only parts were edited since. */
        fun of(document: Document, before: SearchSkips?): SearchSkips {
            val was = before?.document
            // An assembly's switch, or the assemblies otherwise changed, may leave out parts no edit of theirs changed.
            val changed = was?.takeIf { it.assemblies === document.assemblies }?.let { document.partsById.changedFrom(it.partsById) }
            // A part's own switch flipped leaves out its instances too, which no edit of theirs changed.
            val flipped = changed?.any { id ->
                was.partsById[id]?.let { old -> document.partsById[id]?.let { it.ignoreOverlaps != old.ignoreOverlaps } } == true
            } == true
            if (before == null || changed == null || flipped) {
                val all = document.parts.filter { searchIgnores(document, it.id) }.mapTo(HashSet()) { it.id }
                return SearchSkips(document, all, moved = before != null && all != before.skipped)
            }
            var skipped: Set<PartId> = before.skipped
            for (id in changed) {
                val ignored = searchIgnores(document, id)
                if (ignored != (id in skipped)) skipped = if (ignored) skipped + id else skipped - id
            }
            // A part left out or put back by an edit that changed nothing it makes, as one put in another assembly.
            return SearchSkips(document, skipped, moved = skipped !== before.skipped)
        }
    }
}

/**
 * Where the two parts of the overlap picked collision, a warning or one no thicker than the threshold, as the view draws it
 * from the part being edited: see-through, in the colour of a cut, and only while its two parts are picked whole; no
 * other collision is drawn (regression case 573).
 */
internal fun Session.collisionBodies(): List<SceneBody> {
    if (gesturing || document.parts.size < 2) return emptyList()
    val collision = pickedCollision() ?: return emptyList()
    val picked = colliding?.let { it.collisions + it.thinner }.orEmpty().indexOf(collision).takeIf { it >= 0 } ?: return emptyList()
    val seen = viewFrame().inverse()
    return colliding?.overlapOf(collision).orEmpty().mapIndexed { piece, drawn ->
        SceneBody("$COLLISION$picked.$piece", drawn.body, drawn.mesh, drawn.color)
    }
        .map { shown -> if (seen == Transform.IDENTITY) shown else shown.movedBy(seen) }
}

/**
 * Finishes here the search for collisions the last evaluation left, where nothing runs beside the engine to do it
 * ([Evaluations.hasBesides]): as a test asks for the collisions it checks.
 */
internal fun Session.searchCollisions() {
    val search = collisionSearch ?: collisionMeasuring ?: return
    collisionMeasuring = null
    search.measuringAll = true
    while (!search.done) search.step()
    collisionSearch = null
    collisionPairsAsked += search.uncounted()
    collisionPartsHeld += search.partsHeld
    colliding = search.found()
    // Come to rest as a search behind the engine ends: what was worked out for it let go but the open part's.
    if (!evaluating) comeToRest()
}

/**
 * Drops the search for collisions under way, if any, for [next], which starts from what it answered: its pairs being
 * asked of parts [next] has as they were go on to their answers, which [next] takes, and the rest stop. What it asked
 * is counted.
 */
internal fun Session.dropCollisionSearch(next: Colliding.Search?) {
    collisionMeasuring?.takeIf { it !== next }?.drop(next)
    collisionMeasuring = null
    val search = collisionSearch ?: return
    collisionSearch = null
    search.drop(next)
    collisionPairsAsked += search.uncounted()
    collisionPartsHeld += search.partsHeld
}

/** Whether the body [body] of the scene is where parts collide, drawn and never picked. */
fun colliding(body: String): Boolean = body.startsWith(COLLISION)

/** The overlap between the two parts picked whole, a warning or one no thicker than the threshold; null where none. */
internal fun Session.pickedCollision(): Collision? = partsToJoin()?.let { (a, b) ->
    (collisions() + thinnerOverlaps()).firstOrNull { setOf(it.a, it.b) == setOf(a, b) }
}

/** Picks the two parts of [collision] whole, so its overlap is drawn, and frames them; measured first if it is not yet. */
internal fun Session.showCollision(collision: Collision) {
    view.select(Selection.Rows(listOf(Selection.Part(collision.a), Selection.Part(collision.b))))
    view.frameSelection()
    measureFirst(collision)
}

/** Has the collision picked, if any, measured before any other where it is not yet ([Colliding.Search.measureFirst]). */
internal fun Session.measurePicked() {
    pickedCollision()?.let(::measureFirst)
}

private fun Session.measureFirst(collision: Collision) {
    if (collision.volume.isNaN()) (collisionSearch ?: collisionMeasuring)?.measureFirst(collision.a to collision.b)
}

/** How a collision not yet measured is said: that its two parts overlap, by how much still being worked out. */
internal val MEASURING_SAYS: String get() = Language.spoken.byHowMuchStillBeingMeasured()

/** [collision] in words: its two parts and how much space they share. */
internal fun Session.collisionInWords(collision: Collision): String =
    "${document.part(collision.a).name} and ${document.part(collision.b).name} overlap" +
        if (collision.volume.isNaN()) MEASURING_SAYS else " by ${Units.shown.volume(collision.volume)}"

/** The collisions of [part] in words, each with the other part and how much space they share. */
internal fun Session.collisionsOf(part: PartId?): List<String> =
    collisions().filter { part == null || it.a == part || it.b == part }.map { collisionInWords(it) }

/**
 * Where the parts collide, found once an evaluation ends, behind the engine, and meshed there ([Search]): the [collisions],
 * each one's overlap as drawn ([overlapOf]), and the pairs [uncompared]. Each pair's answer is kept with
 * what it read, the two parts as made (each evaluation the same object while a part is unchanged) and where they stand:
 * a later search asks only the pairs of a part that changed or moved, and the parts' boxes that do not meet are never
 * compared.
 */
internal class Colliding private constructor(
    private val boxes: PartBoxes,
    private val threshold: String,
    private val kept: PartPairs<Kept> = PartPairs.empty(),
    val collisions: PartPairs<Collision> = PartPairs.empty(),
    val thinner: PartPairs<Collision> = PartPairs.empty(),
    val uncompared: PartPairs<Uncompared> = PartPairs.empty(),
    private val waiting: PartPairs<Pair<PartId, PartId>> = PartPairs.empty(),
    private val measuring: PartPairs<Pair<PartId, PartId>> = PartPairs.empty(),
    private val pending: PartPairs<Int> = PartPairs.empty(),
) {
    private fun answerOf(pair: Pair<PartId, PartId>): Kept? = boxes.keyOf(pair)?.let(kept::valueAt)

    /** The overlap meshed when its pair was answered, shared while the answer stands. */
    fun overlapOf(collision: Collision): List<SceneBody> = answerOf(collision.a to collision.b)?.takeIf { kept ->
        (kept.answer as? CollisionAnswer.Compared)?.let { it.collision == collision || it.thinner == collision } == true
    }?.drawn.orEmpty()

    private fun withBoxes(boxes: PartBoxes) =
        Colliding(boxes, threshold, kept, collisions, thinner, uncompared, waiting, measuring, pending)

    private fun partKey(part: PartId) = checkNotNull(boxes.keyOf(part to part))

    private fun PartPairs<Int>.counting(part: PartId, change: Int): PartPairs<Int> {
        val key = partKey(part)
        val count = (valueAt(key) ?: 0) + change
        return with(key, count.takeUnless { it == 0 })
    }

    // One edit updates all ordered views together, including the queues a later search resumes.
    private fun replacing(key: Long, pair: Pair<PartId, PartId>?, result: Kept?): Colliding {
        val answer = result?.answer
        val collision = when (answer) {
            is CollisionAnswer.Compared -> answer.collision
            CollisionAnswer.Overlapping -> checkNotNull(pair).let { (a, b) -> Collision(a, b, Double.NaN, emptyList(), Double.NaN) }
            else -> null
        }
        val unknown = when {
            pair == null -> null
            answer == null -> Uncompared(pair.first, pair.second, null)
            answer is CollisionAnswer.Refused -> Uncompared(pair.first, pair.second, answer.failure)
            else -> null
        }
        val was = waiting.valueAt(key) ?: measuring.valueAt(key)
        val now = pair?.takeIf { answer == null || answer == CollisionAnswer.Overlapping }
        val needed = when {
            was == now -> pending
            was != null -> pending.counting(was.first, -1).counting(was.second, -1)
            now != null -> pending.counting(now.first, 1).counting(now.second, 1)
            else -> pending
        }
        return Colliding(
            boxes,
            threshold,
            kept.with(key, result),
            collisions.with(key, collision),
            thinner.with(key, (answer as? CollisionAnswer.Compared)?.thinner),
            uncompared.with(key, unknown),
            waiting.with(key, pair?.takeIf { answer == null }),
            measuring.with(key, pair?.takeIf { answer == CollisionAnswer.Overlapping }),
            needed,
        )
    }

    /** A pair's answer with what it read, and its overlap meshed as the view draws it. */
    private class Kept(
        val made: Pair<Evaluation, Evaluation>,
        val at: Pair<Transform, Transform>,
        val threshold: String,
        val answer: CollisionAnswer,
        val drawn: List<SceneBody>,
    ) {
        fun reads(parts: Pair<Evaluation, Evaluation>, placed: Pair<Transform, Transform>, over: String): Boolean =
            made.first === parts.first && made.second === parts.second && at == placed && threshold == over
    }

    /**
     * A search for where [document]'s parts collide, its parts made as [evaluationOf] gives them and placed as [placing]
     * says, [before] what was last found, or [previous] the search it was dropped for ([drop]): a pair answered of the
     * same two parts as made, standing where they stood, is not asked again, and one [previous] was asking goes on to
     * its answer, taken here. On the RC buggy the search began again each time a part's fillets were found as it opened,
     * 95 times, the pairs it was asking lost each time. The others are asked one at a time ([step]), so other work is
     * done, or the search dropped ([drop]), between any two pairs and through any one. A pair's intersection may take
     * the kernel a minute where two parts touch along spline faces: the pairs are asked in the order of the work each is
     * likely to take, read from their faces before any is done ([Interference.Candidates.likelyWork]), the least first,
     * and each once, to its end. Up to [width] pairs are asked side by side, each by a worker of its own with its
     * own copies of the parts' bodies ([Interference.Candidates.workers]), [onOwnThreads] on a thread each, else one
     * after another; and on their own threads, a pair begun when fewer pairs are left to begin than there are workers
     * has the traces of its intersection shared out among [split] pieces ([alongside]), as many as pairs are asked side
     * by side, since the workers would otherwise stand idle: every answer is the one asked alone would give.
     * [evaluationOf] must give the same evaluation of a part each time, on any thread. Where it gives them from
     * [madeFrom], an edit ([dittocad.model.evaluation.EditedMap]) of the map [before]'s search read, only the parts that edit
     * changed are boxed again.
     */
    class Search(
        document: Document,
        evaluationOf: (PartId) -> Evaluation,
        placing: JointPlacing,
        private val before: Colliding?,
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
        private class Asking(val candidates: Interference.Candidates, initial: Colliding) {
            @Volatile
            var found = initial

            // Equal work keeps document order.
            val ask = ArrayDeque(
                initial.waiting.map { it to candidates.likelyWork(it) }
                    .sortedBy { it.second }
                    .map { it.first },
            )

            var measure = initial.measuring

            // Only a pair without a yes or no still needs meshes to decide whether to intersect.
            val testing = ask.flatMapTo(HashSet()) { it.toList() }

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
            Asking(candidates, carried(candidates.boxes, from))
        }

        /** How many pair entries were visited to carry answers across this edit. */
        internal var pairsVisited = 0
            private set

        private fun carried(boxes: PartBoxes, from: Colliding?): Colliding {
            val changes = boxes.changedPairs
            val use = from?.takeIf { it.threshold == threshold }
            fun keep(current: Colliding, key: Long, pair: Pair<PartId, PartId>): Colliding {
                pairsVisited++
                val answer = use?.answerOf(pair)?.takeIf { it.reads(madeOf(pair), placedOf(pair), threshold) }
                return current.replacing(key, pair, answer)
            }
            if (use == null || changes == null) {
                return boxes.pairs.fold(Colliding(boxes, threshold)) { current, pair ->
                    keep(current, checkNotNull(boxes.keyOf(pair)), pair)
                }
            }
            // Drop old positions before filling any new one, as a place may now belong to another part.
            val left = changes.previous.keys.fold(use) { current, key ->
                pairsVisited++
                current.replacing(key, null, null)
            }
            return changes.current.entries.fold(left.withBoxes(boxes)) { current, (key, pair) -> keep(current, key, pair) }
        }

        private val asking: Asking by pairsFound

        /** Whether its pairs are found: by its first [step], or by what asks after them first. */
        internal val begun: Boolean get() = pairsFound.isInitialized()

        private val candidates get() = asking.candidates
        private val ask get() = asking.ask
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
        val left: Int get() = if (begun) ask.size + (if (measuringAll) measure.size else 0) + inFlight.size else 0

        /** How many collisions found are still to be measured: none before the pairs are found. */
        val unmeasured: Int get() = if (begun) measure.size + inFlight.values.count { it.second == MEASURE } else 0

        /**
         * Whether every collision found is measured, the least likely work first ([Interference.Candidates.likelyWork]),
         * as while nothing else runs, or a test asks for every collision's volume. Else a collision is measured only once
         * shown or picked ([measureFirst]): proving that two parts overlap is cheap, measuring by how much was most of the
         * RC buggy's search (decisions, 2026-12-02).
         */
        @Volatile
        var measuringAll = false

        // The collisions to be measured before any pair is asked: those shown or picked, written on the window's thread.
        @Volatile
        private var firstMeasures: Set<Pair<PartId, PartId>> = emptySet()

        /** Has the collision of [pair], once found, measured before any other pair is asked. */
        fun measureFirst(pair: Pair<PartId, PartId>) {
            firstMeasures = firstMeasures + pair
        }

        // How much work measuring each collision is likely to take, read once.
        private val measureWork = HashMap<Pair<PartId, PartId>, Long>()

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
         * How many bodies in pairs needing a yes or no have no mesh yet, each intersected exactly with every
         * body its box meets: found from those parts alone, never from every part, and none before its pairs are found.
         */
        internal fun unmeshed(): Int = if (!begun) {
            0
        } else {
            asking.testing.sumOf { part ->
                partsTallied++
                made(part).bodies.values.count { meshOf(part, it.solid) == null }
            }
        }

        /** How many parts were gone over to tell how many bodies have no mesh yet ([unmeshed]): work, counted. */
        internal var partsTallied = 0
            private set

        /** How many pairs this search has asked the kernel about, a collision's measure counted again: work, counted. */
        var asked = 0
            private set

        // How many of the pairs [asked] were counted already ([uncounted]).
        private var counted = 0

        /** How many pairs were asked since this was last asked: a search measuring after it ended is counted once more, for those alone. */
        fun uncounted(): Int = (asked - counted).also { counted = asked }

        /** Whether every pair has its answer, and every collision wanted measured is ([measuringAll]), or the search was dropped. */
        val done: Boolean get() = !wanted ||
            (ask.isEmpty() && inFlight.isEmpty() && if (measuringAll) measure.isEmpty() else shown() == null)

        /** Whether every pair has its yes or no, and only collisions' measures are left: what is found so far is worth showing. */
        val settling: Boolean get() = ask.isEmpty() && inFlight.values.none { it.second == ASK }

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
        private fun settled(): Colliding? {
            if (!begun) return previous?.settled() ?: before
            while (inFlight.isNotEmpty()) taken(started.next())
            return soFar()
        }

        private fun madeOf(pair: Pair<PartId, PartId>) = made(pair.first) to made(pair.second)

        private fun placedOf(pair: Pair<PartId, PartId>) =
            (placements[pair.first] ?: Transform.IDENTITY) to (placements[pair.second] ?: Transform.IDENTITY)

        /**
         * Asks pairs until the next answer comes: up to [width] of them side by side, a worker of its own each, and a
         * worker free again given the next pair at once, the least likely work first.
         */
        fun step(): Search = also {
            if (!wanted) return@also
            candidates.workers(width)
            while (inFlight.size < width) {
                val (pair, stage) = next() ?: break
                start((0 until width).first { it !in inFlight }, pair, stage)
            }
            if (inFlight.isEmpty()) return@also
            val worker = taken(started.next())
            if (!wanted) return@also
            answered?.let(::resting)
            // Only the worker just done lets go of what it holds of the parts no pair left reads: the others are still
            // asking on theirs, and let go of them once done.
            val from = asking.letGo[worker] ?: 0
            val gone = asking.gone.subList(from, asking.gone.size)
            goneOver += gone.size
            candidates.letGo(worker, gone)
            asking.letGo[worker] = asking.gone.size
        }

        /**
         * The pair to ask next, and of which stage: a collision shown or picked measured first, then a pair's yes or no,
         * then, where every collision is wanted measured ([measuringAll]), the one likely the least work.
         */
        private fun next(): Pair<Pair<PartId, PartId>, Int>? {
            val shown = shown()
            val pair = shown ?: ask.firstOrNull() ?: measure.takeIf { measuringAll }?.minByOrNull { pair ->
                measureWork.getOrPut(pair) { candidates.likelyWork(pair) }
            }
            val stage = if (shown == null && pair != null && ask.firstOrNull() == pair) ASK else MEASURE
            if (pair == null) return null
            if (stage == ASK) ask.removeFirst() else asking.measure = measure.with(checkNotNull(candidates.boxes.keyOf(pair)), null)
            return pair to stage
        }

        private fun shown(): Pair<PartId, PartId>? {
            val first = firstMeasures
            if (first.isEmpty()) return null
            return first.mapNotNull(candidates.boxes::keyOf).filter { measure.valueAt(it) != null }.minOrNull()?.let(measure::valueAt)
        }

        private fun queueOf(stage: Int): List<Pair<PartId, PartId>> = if (stage == ASK) ask else measure

        /**
         * Starts the [worker]-th asking [pair], of [stage]'s pairs. One begun where fewer pairs are left to begin than
         * workers, so that some will stand idle while it is asked, has its traces shared out, each piece on its own copies.
         */
        private fun start(worker: Int, pair: Pair<PartId, PartId>, stage: Int) {
            inFlight[worker] = pair to stage
            asked++
            val shared = onOwnThreads && queueOf(stage).size < width
            val pieces = if (shared) alongsides.getOrPut(worker) { alongside(worker, split) } else Tasks.ONE_BY_ONE
            // Whether they collide first, from their meshes where those show it surely; how much once every pair is answered.
            val settling = stage != MEASURE
            started.start(worker) { candidates.asked(pair, worker, pieces, settling) { going(pair) } }
        }

        /** Takes [came], a worker's answer, and gives the worker: an answer had is kept, the search dropped or not. */
        private fun taken(came: Pair<Int, CollisionAnswer>): Int {
            val (worker, answer) = came
            val (pair, stage) = checkNotNull(inFlight.remove(worker))
            answered = null
            // Stopped: what was asked is let go.
            if (answer == CollisionAnswer.Dropped) return worker
            answered = pair
            val key = checkNotNull(candidates.boxes.keyOf(pair))
            if (answer == CollisionAnswer.Overlapping && wanted) asking.measure = measure.with(key, pair)
            val result = Kept(madeOf(pair), placedOf(pair), threshold, answer, drawn(answer))
            asking.found = asking.found.replacing(key, pair, result)
            goneOver++
            if (answer != CollisionAnswer.Overlapping) ended(pair)
            if (((answer as? CollisionAnswer.Compared)?.collision != null && stage != MEASURE) ||
                answer == CollisionAnswer.Overlapping
            ) {
                collisionsFound++
            }
            return worker
        }

        // [pair] answered for good: a part no pair left reads has what was placed of it once for every worker let go.
        private fun ended(pair: Pair<PartId, PartId>) {
            for (part in listOf(pair.first, pair.second)) {
                val found = asking.found
                if (found.pending.valueAt(found.partKey(part)) != null) continue
                asking.gone += part
                candidates.letGo(part)
                goneOver++
            }
        }

        // The pair the last answer taken was of, where it was answered and not dropped.
        private var answered: Pair<PartId, PartId>? = null

        // The parts of pairs answered that no pair being asked or asked next reads, not yet handed out by [partsResting].
        private val restingSince = ArrayList<PartId>()

        /**
         * Lets go of what was read of the shapes of the parts of [pair], just answered, that no pair being asked or asked
         * next reads: what a pair reads of its surfaces is its own work, little of it read again by a later pair of one of
         * its parts. Held to each part's last pair, the pairs being asked cheapest first, the RC buggy's search held its
         * curvature pieces of most parts at once, 0.7 GB live (2026-12-01).
         */
        private fun resting(pair: Pair<PartId, PartId>) {
            val next = (ask.firstOrNull() ?: measure.firstOrNull())?.toList().orEmpty()
            for (part in pair.toList().distinct()) {
                if (part in next || inFlight.values.any { (asked, _) -> part == asked.first || part == asked.second }) continue
                candidates.letGoOfReads(part)
                restingSince += part
            }
        }

        // How many of the parts no pair left reads were handed out by [partsResting].
        private var partsHandedOut = 0

        /**
         * The parts whose reads may be let go since this was last asked: those no pair left reads, in the order they came
         * to it, and those of the pairs answered that no pair being asked or asked next reads ([resting]). What was read of
         * their shapes is let go by the caller, never kept to the end of the search (owner, 2026-12-01).
         */
        fun partsResting(): List<PartId> {
            if (!begun) return emptyList()
            val gone = asking.gone
            val done = gone.subList(partsHandedOut, gone.size).toList().also { partsHandedOut = gone.size }
            return (done + restingSince).distinct().also { restingSince.clear() }
        }

        // The pairs being asked, by the worker asking each, with its stage; and how their answers come.
        private val inFlight = HashMap<Int, Pair<Pair<PartId, PartId>, Int>>()
        private val started = Started<CollisionAnswer>(aside = width > 1 && onOwnThreads)
        private val alongsides = HashMap<Int, Tasks>()

        private fun drawn(answer: CollisionAnswer): List<SceneBody> {
            val compared = answer as? CollisionAnswer.Compared ?: return emptyList()
            // Each overlap meshed on a copy of itself: what meshing searched and kept on its surfaces is let go with the
            // copy, and the overlap kept for as long as its pair's answer stands holds nothing of it.
            return listOfNotNull(compared.collision, compared.thinner).flatMap { it.overlap }.mapNotNull { body ->
                val meshed = body.unsearched()
                (Tessellator(Session.CHORD_TOLERANCE).mesh(meshed) as? Outcome.Done)?.value?.let { mesh ->
                    SceneBody(COLLISION, body, mesh.onto(body, meshed), COLLISION_COLOUR)
                }
            }
        }

        /** The immutable result as the last answer left it. */
        fun found(): Colliding = asking.found.also { looked++ }

        /**
         * What to show now, [shown] being what is shown: what is found, where its collisions differ from those shown or all
         * is asked; else null, and nothing is drawn anew. A collision shows as soon as it is found, never only once every
         * pair has been asked once: on the RC buggy that was most of a minute after opening.
         */
        fun toShow(shown: Colliding?): Colliding? {
            // Nothing found to show since [shown] was last looked at: an answer with no collision changes no collision shown, and
            // all that is found is not made anew for each pair asked, every pair's answer looked over each time (the RC
            // buggy's, on the window's thread, after each of its pairs).
            if (!done && shown === comparedWith && collisionsFound == comparedAt) return null
            return found().takeIf { done || shown == null || !it.collisions.sameEntriesAs(shown.collisions) }.also {
                comparedWith = it ?: shown
                comparedAt = collisionsFound
            }
        }

        // How many collisions the pairs asked have found, and what was shown and how many were found when it was last looked at.
        @Volatile
        private var collisionsFound = 0
        private var comparedWith: Colliding? = null
        private var comparedAt = -1

        /**
         * [found], asked from any thread, as the last answer left it: what a later search starts from, so a pair this one
         * answered before it was dropped is not asked again. An edit made while the search ran once dropped every pair
         * answered since the collisions were last shown, and steady edits kept the search from ever finishing. Before its
         * pairs are found, what it began from.
         */
        fun soFar(): Colliding? = if (begun) asking.found else previous?.soFar() ?: before

        /** How many times the view asked for a snapshot. */
        internal var looked = 0
            private set
    }

    private companion object {
        // Which pairs a pair being asked is of: asked for its yes or no, or a collision being measured.
        const val ASK = 0
        const val MEASURE = 1
    }
}

internal const val COLLISION = "collision:"

// An overlap is a warning, drawn in the warning colour, never a failure's red (regression case 618).
internal val COLLISION_COLOUR = WarningColour.toRgb()
