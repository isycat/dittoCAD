package dittocad.kernel.construct

import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName

/**
 * How many moves have been begun, their corners placed, and how many bodies they have built and checked, since the
 * kernel was loaded: what a test counts that work by, whatever else the machine does. Read between two points of one
 * thread's work.
 */
object MoveWork {
    var begun: Long = 0L
        internal set
    var built: Long = 0L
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

    /**
     * How many times an edge of a face carried along a face moved could not be fitted as the face goes there: each such
     * fit tries every halving of the curve's pieces before it says so.
     */
    var edgesRefused: Long = 0L
        internal set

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
 * made. Dropped where [going] says the work is wanted no more, asked before each move begun. A slot's round moves
 * with the slot it rounds where [chain] says so ([FaceMoves.moverOf]).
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

    /** One body of the walk, and its face moved on from it. */
    private inner class Step(val at: Body) {
        private val mover by lazy { FaceMoves.moverOf(at, face, sign, tolerance, chain) }

        fun moving(by: Double): Resurfacing = Resurfacing(at, mover(by), tolerance, going = going)

        /** What [ask] says of the face moved [by]: no where the move is refused, or the kernel stops on a fault of its own in it. */
        fun asked(by: Double, ask: (Resurfacing) -> Boolean): Boolean {
            whileWanted(going)
            return outcomeOf { FaceMoves.refusingFaults(face) { ask(moving(by)) } }.orNull() ?: false
        }

        /** The body with the face moved [by], or what refused it. */
        fun made(by: Double): Outcome<Body> = outcomeOf { FaceMoves.refusingFaults(face) { moving(by).result() } }

        /** How far short of [limit] the face goes from here in one move as [ask] asks of it. */
        fun lastThat(limit: Double, ask: (Resurfacing) -> Boolean): Double = lastThat(limit, at.bounds.size.length) { asked(it, ask) }
    }

    /** As far as the face goes towards [limit], a distance more than nothing. */
    fun towards(limit: Double): Stand = onward(Step(body), 0.0, limit, STAGES)

    /** The body with the face moved as far as [stand] says it goes. */
    fun moved(stand: Stand): Body = Step(stand.at).moving(stand.onward).result()

    private tailrec fun onward(step: Step, done: Double, limit: Double, stages: Int): Stand {
        val left = limit - done
        if (step.asked(left, Resurfacing::settles)) return Stand(step.at, done, left, arrives = true)
        // A face that does not go the least way, as its faces meet now or through a change made at once, has no stretch
        // to be taken over. One whose faces meet anew as soon as it moves at all, as at a corner of four whose surfaces
        // meet only there, goes as far as that change settles, and is taken half way there to make it.
        val now = step.asked(RESOLUTION, Resurfacing::meetsAsItDid)
        if (!now && !step.asked(RESOLUTION, Resurfacing::settles)) return Stand(step.at, done, 0.0, arrives = false)
        val settled = step.lastThat(left, Resurfacing::settles)
        val unchanged = when {
            !now -> 0.0
            step.asked(settled, Resurfacing::meetsAsItDid) -> settled
            else -> step.lastThat(settled, Resurfacing::meetsAsItDid)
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
         * The furthest of nothing to [limit], which does not hold, that [holds], to [RESOLUTION]: sought from [scale]
         * out, doubling, and then by halving between the last that held and the first that did not.
         */
        fun lastThat(limit: Double, scale: Double, holds: (Double) -> Boolean): Double {
            val out = generateSequence(scale) { it * 2 }.takeWhile { it < limit }.toList()
            val failed = out.indexOfFirst { !holds(it) }.takeIf { it >= 0 } ?: out.size
            return generateSequence(out.getOrElse(failed - 1) { 0.0 } to out.getOrElse(failed) { limit }) { (good, bad) ->
                ((good + bad) / 2).let { if (holds(it)) it to bad else good to it }
            }.first { (good, bad) -> bad - good <= RESOLUTION }.first
        }
    }
}
