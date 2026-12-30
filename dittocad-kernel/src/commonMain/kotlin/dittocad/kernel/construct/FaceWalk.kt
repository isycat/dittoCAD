package dittocad.kernel.construct

import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.concurrent.Volatile

/**
 * How many moves have been begun, their corners placed, and how many bodies they have built and checked, since the
 * kernel was loaded: what a test counts that work by, whatever else the machine does. Read between two points of one
 * thread's work.
 */
object MoveWork {
    internal var surfacesRead = 0L
    internal var movingFacesAsked = 0L
    internal var cornersRead = 0L
    internal var edgesRead = 0L
    internal var meetingEnds = 0L
    internal var bodiesAssembled = 0L
    internal var wallWalks = 0L
    internal var wallWalksReused = 0L
    internal var rimEdges = 0L

    var begun: Long = 0L
        internal set
    var built: Long = 0L
        internal set

    /** Edges measured along a pin to place its cut. */
    var pinEdges: Long = 0L
        internal set

    /** How many times the faces round some taken off have been run on to close over them, each way they may close along. */
    var closings: Long = 0L
        internal set

    /** How many times a body has been made ready for a move whatever its distance: its fillets taken off, or its holes filled. */
    var readied: Long = 0L
        internal set

    /** How many times a face beside a face moved has been made ready to be carried along their edge, whatever the distance. */
    var sidesReadied: Long = 0L
        internal set

    /** How many times a face beside a face moved has been carried along their edge, each distance worked out once. */
    var sidesCarried: Long = 0L
        internal set

    /** How many times a move has asked for a file's B-spline edge carried along a face moved beside it. */
    var edgesAsked: Long = 0L
        internal set

    /** How many times such an edge has been carried, each curve, surface and distance once a move. */
    var edgesCarried: Long = 0L
        internal set

    /** How many times the faces beside a moved face have been carried along with it, for one move of a body. */
    var neighboursCarried: Long = 0L
        internal set

    /** Faces asked whether they move when finding their smooth neighbours. */
    internal var smoothCandidates = 0L

    /** How many faces have been asked whether they are carried as a second ring along the faces a moved face carries. */
    var secondRingsAsked: Long = 0L
        internal set

    /**
     * How many times an edge of a face carried along a face moved could not be fitted as the face goes there: each such
     * fit tries every halving of the curve's pieces before it says so.
     */
    var edgesRefused: Long = 0L
        internal set

    /** How many times where three faces of a corner that splits meet has been searched for. */
    var splitMeetings: Long = 0L
        internal set

    var arcChecks: Long = 0L
        internal set

    var railNeighbours: Long = 0L
        internal set

    internal var crossingPairs = 0L

    /** How many times a moved edge has been sought along another for where it passes through a moved surface. */
    var contacts: Long = 0L
        internal set

    /**
     * How far the trial moves of ranges have gone, in millimetres, all added up: a move refused far off costs as much as
     * the way is long.
     */
    var travelled: Double = 0.0
        internal set
}

/**
 * [face] of [body] moved one way along its normal, out for a [sign] of 1 and in for -1, through each change in how its
 * faces meet in turn, where one move cannot make them all from where the corners lie at its end alone: the face is
 * taken to between the first change and the next, the change made there, and on from the body so made, [STAGES] times
 * at most. Where the changes lie is found by halving, to [RESOLUTION], over moves whose corners are placed and whose
 * bodies are not built ([Resurfacing.meetsAsItDid], [Resurfacing.settles]): a body is built only where a change is
 * made. What a walk finds whatever its limit is kept with each body it walks from ([Kept]), so each step of a drag asks
 * only what its own distance changes. Dropped where [going] says the work is wanted no more, asked before each move
 * begun. A slot's round moves with the slot it rounds where [chain] says so ([FaceMoves.moverOf]).
 */
internal class FaceWalk(
    private val body: Body,
    private val face: FaceName,
    private val sign: Double,
    private val tolerance: Tolerance,
    private val going: () -> Boolean,
    private val chain: Boolean = false,
) {
    /**
     * Where a walk stands: the body made with the face [done] along, how far the face goes [onward] from it in one
     * move, whether that [arrives] where the walk was asked to, and what [stopped] a body on the way from being made.
     */
    class Stand(val at: Body, val done: Double, val onward: Double, val arrives: Boolean, val stopped: Failure? = null)

    private val first by lazy { Step(body) }

    internal val kept: Kept get() = first.kept

    internal fun direct(by: Double): Outcome<Resurfacing> {
        val move = first.mover(by)
        return outcomeOf { first.moving(move) }
    }

    /** One body of the walk, and its face moved on from it. */
    private inner class Step(val at: Body) {
        val mover by lazy { FaceMoves.moverOf(at, face, sign, tolerance, chain) }
        private val walks = WallWalks()
        val kept = at.walkAmong.of(Walked(face, sign, tolerance, chain)) { Kept() }

        fun moving(by: Double): Resurfacing = moving(mover(by))

        fun moving(move: SurfaceMove): Resurfacing = Resurfacing(at, move, tolerance, going = going, walks = walks)

        /** What [ask] says of the face moved [by]: no where the move is refused, or the kernel stops on a fault of its own in it. */
        fun asked(by: Double, ask: Ask): Boolean {
            whileWanted(going)
            return outcomeOf { FaceMoves.refusingFaults(face) { ask.of(moving(by)) } }.orNull() ?: false
        }

        /** [asked] at a distance the walk asks whatever its limit, worked out once. */
        fun keptAsked(by: Double, ask: Ask): Boolean = kept.asked(by to ask) { asked(by, ask) }

        /** The body with the face moved [by], or what refused it, made once. */
        fun made(by: Double): Outcome<Body> = kept.made(by) { outcomeOf { FaceMoves.refusingFaults(face) { moving(by).result() } } }

        /**
         * How far short of [limit], where [ask] does not hold, the face goes from here in one move as [ask] asks of it:
         * found once for every limit past it, unless the limit itself ended the search ([Found.open]).
         */
        fun lastThat(limit: Double, ask: Ask): Double {
            val scale = at.bounds.size.length
            val far = limit > scale
            kept.last(ask, far)?.takeIf { it.value < limit && (!it.open || it.limit == limit) }?.let { return it.value }
            return lastThat(limit, scale) { asked(it, ask) }.copy(limit = limit).also { kept.found(ask, far, it) }.value
        }
    }

    /** What a walk asks of the face moved: whether every change its faces meet settles, or whether they meet as they did. */
    enum class Ask(val of: (Resurfacing) -> Boolean) {
        SETTLES(Resurfacing::settles),
        MEETS(Resurfacing::meetsAsItDid),
    }

    /** The walks of one face one way from a body, by which what they find is kept with the body. */
    data class Walked(val face: FaceName, val sign: Double, val tolerance: Tolerance, val chain: Boolean)

    /**
     * The furthest place an ask held, [value], found up to [limit]: [open] where the limit itself was the first place
     * it did not hold, so another limit may find another place.
     */
    data class Found(val value: Double, val open: Boolean, val limit: Double = 0.0)

    /**
     * What the walks of a face from one body find whatever their limit: each answer at a distance any limit asks, the
     * furthest places found, and each body made where the faces change. Two threads may both work one out; either is
     * the same.
     */
    class Kept {
        @Volatile
        private var answers: Map<Pair<Double, Ask>, Boolean> = emptyMap()

        @Volatile
        private var lasts: Map<Pair<Ask, Boolean>, Found> = emptyMap()

        @Volatile
        private var bodies: Map<Double, Outcome<Body>> = emptyMap()

        internal fun asked(key: Pair<Double, Ask>, ask: () -> Boolean): Boolean =
            answers[key] ?: ask().also { answers = answers + (key to it) }

        internal fun made(by: Double, make: () -> Outcome<Body>): Outcome<Body> = bodies[by] ?: make().also { bodies = bodies + (by to it) }

        internal fun last(ask: Ask, far: Boolean): Found? = lasts[ask to far]

        internal fun found(ask: Ask, far: Boolean, found: Found) {
            lasts = lasts + ((ask to far) to found)
        }
    }

    /** As far as the face goes towards [limit], a distance more than nothing. */
    fun towards(limit: Double): Stand = onward(first, 0.0, limit, STAGES)

    /** The body with the face moved as far as [stand] says it goes. */
    fun moved(stand: Stand): Body = (if (stand.at === body) first else Step(stand.at)).moving(stand.onward).result()

    private tailrec fun onward(step: Step, done: Double, limit: Double, stages: Int): Stand {
        val left = limit - done
        if (step.asked(left, Ask.SETTLES)) return Stand(step.at, done, left, arrives = true)
        // A face that does not go the least way, as its faces meet now or through a change made at once, has no stretch
        // to be taken over. One whose faces meet anew as soon as it moves at all, as at a corner of four whose surfaces
        // meet only there, goes as far as that change settles, and is taken half way there to make it.
        val now = step.keptAsked(RESOLUTION, Ask.MEETS)
        if (!now && !step.keptAsked(RESOLUTION, Ask.SETTLES)) return Stand(step.at, done, 0.0, arrives = false)
        val settled = step.lastThat(left, Ask.SETTLES)
        val unchanged = when {
            !now -> 0.0
            step.keptAsked(settled, Ask.MEETS) -> settled
            else -> step.lastThat(settled, Ask.MEETS)
        }
        val to = (unchanged + settled) / 2
        // Where the first change and the next lie together, the first cannot be made on its own.
        val next = if (stages == 0 || settled - unchanged <= RESOLUTION) null else step.made(to)
        return when (next) {
            null -> Stand(step.at, done, settled, arrives = false)
            is Outcome.Failed -> Stand(step.at, done, unchanged, arrives = false, next.failure)
            is Outcome.Done -> onward(Step(next.value), done + to, limit, stages - 1)
        }
    }

    companion object {
        /** How finely a face's way is found, in millimetres: a micrometre, finer than any size is written to. */
        const val RESOLUTION = 1e-3

        // How many changes in how its faces meet a face is moved through one after another, at most.
        private const val STAGES = 16

        /**
         * The furthest of nothing to [limit], which does not hold, that [holds], to [RESOLUTION], among places [scale]
         * halved or doubled and then halving between them: short of [scale], from the last such place short of [limit]
         * in, halving, until one holds; past it, from [scale] out, doubling, until one does not. Short of [scale], what
         * is found is the same for every limit past it, and so it is past [scale] unless [limit] ended the search.
         */
        fun lastThat(limit: Double, scale: Double, holds: (Double) -> Boolean): Found {
            val (good, bad) = if (limit <= scale) inward(limit, scale, holds) else outward(limit, scale, holds)
            val found = halved(good, bad, holds)
            // Twice the last place in that held lies past the limit untried: what holds again past where it did not is
            // sought short of the limit.
            if (found >= limit) return Found(halved(good, limit, holds), open = true)
            return Found(found, open = limit > scale && bad == limit)
        }

        private fun halved(good: Double, bad: Double, holds: (Double) -> Boolean): Double = generateSequence(good to bad) { (good, bad) ->
            ((good + bad) / 2).let { if (holds(it)) it to bad else good to it }
        }.first { (good, bad) -> bad - good <= RESOLUTION }.first

        // The last of [scale] halved short of [limit] that holds, halving in from there, and the one twice it, which does not.
        private fun inward(limit: Double, scale: Double, holds: (Double) -> Boolean): Pair<Double, Double> {
            var at = scale
            while (at >= limit) at /= 2
            while (at > RESOLUTION && !holds(at)) at /= 2
            return if (at > RESOLUTION) at to at * 2 else 0.0 to at * 2
        }

        // The last of [scale] doubled short of [limit] that holds, and the next, or [limit], which does not.
        private fun outward(limit: Double, scale: Double, holds: (Double) -> Boolean): Pair<Double, Double> {
            val out = generateSequence(scale) { it * 2 }.takeWhile { it < limit }.toList()
            val failed = out.indexOfFirst { !holds(it) }.takeIf { it >= 0 } ?: out.size
            return out.getOrElse(failed - 1) { 0.0 } to out.getOrElse(failed) { limit }
        }
    }
}
