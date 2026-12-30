package dittocad.kernel.construct

import dittocad.kernel.construct.FaceWalk.Companion.RESOLUTION
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesHoldingWhere
import dittocad.kernel.topology.over
import dittocad.kernel.topology.signedDistanceRange
import dittocad.kernel.topology.turnsAlong
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.round

/** Work done searching for turning faces along a move range: counted, never timed. */
internal object MoveRangeWork {
    @Volatile
    var turnFacesChecked = 0L
        internal set
}

/**
 * How far [face] of [body] moves along its outward normal, in and out, as [Shells.moveFace] moves it, found with a
 * handful of bodies built, however large the body. Each way the least move is tried first: where it is refused the
 * face does not go that way, and one move has said so. How far the faces round it can be made to meet as they lie is
 * then found from corners placed alone ([FaceWalk]), no body built but one for each change in how they meet on the
 * way, and one move there says whether the face goes that far. Where it does not, it has run into its body sooner: how
 * far it goes is sought among the distances at which it passes a point its body turns at ([FaceMoves.passingsOf]), a
 * move tried in the middle of a stretch between two of them next to each other, where it reaches nothing new. A way
 * no move is refused up to [FAR] has no end.
 *
 * The end is found to [RESOLUTION]. Within that last micrometre the furthest that goes is tried first of where the
 * face comes to a point its body turns at and of the whole micrometre, so a face brought to touch a hole ends exactly
 * where they touch. A face is taken to go every way short of one it goes. Dropped where [going] says the range is
 * wanted no more, asked before each move.
 */
internal class MoveRange(
    private val body: Body,
    private val face: FaceName,
    private val tolerance: Tolerance,
    private val going: () -> Boolean,
) {
    /** What the trial moves make ready whatever their distance, made once for them all. */
    private val ready = FaceMoves.Ready()

    private val passings: List<Double> by lazy { body.faceNamed(face)?.let { FaceMoves.passingsOf(body, it) }.orEmpty() }

    private val rounds: List<Round> by lazy { Rounds.withSwept(body, tolerance.over(body)) }

    /** How far out the face goes as a stretch of a chamfer that turns round corners, which then closes; null where it is none. */
    private val closes: Double? by lazy { if (chamfer == null) ChamferChains.closesAt(body, face, tolerance) else null }

    /** Whether the face is a slot's round, which moves with the slot ([Slots.slotRound]). */
    private val slot: Boolean by lazy { Slots.slotRound(body, face, tolerance.over(body)) }

    /**
     * Whether the face is a fillet, the ball where fillets meet or a stretch of a chamfer round corners: a move makes
     * it anew at another size, and no walk follows it.
     */
    private val round: Boolean by lazy {
        Rounds.roundOf(body, face, tolerance.over(body)) != null || rounds.any { face in it.chain } || closes != null
    }

    /** Whether the face may go further than its faces can be made to meet as they lie: with the fillets beside it off. */
    private val unrounds: Boolean by lazy { rounds.any { face in it.sides.first || face in it.sides.second } }

    /** The face as a chamfer, which a move cuts again at its new size ([ChamferMoves]): no walk follows it. */
    private val chamfer: Chamfer? by lazy { ChamferMoves.isolatedOf(body, face, tolerance) }

    /**
     * A chamfer's ends are read off its section, each tried by one move ([ChamferMoves.ends]), as is where a chamfer
     * round corners closes; an end that move does not make is sought.
     */
    fun found(): ClosedFloatingPointRange<Double> {
        val ends = chamfer?.let {
            whileWanted(going)
            ChamferMoves.ends(body, it, tolerance)
        }
        val shut = shuts
        return (
            ends?.first ?: shut?.takeIf {
                it < 0.0
            } ?: reach(-1.0)
            )..(ends?.second ?: closes?.takeIf(::moves) ?: shut?.takeIf { it > 0.0 } ?: reach(1.0))
    }

    /**
     * Where the face, a fillet, closes to the sharp edge it rounds: out from an outside edge, in from an inside corner.
     * Moved further it is gone all the same, so its range ends there; null where it is no fillet.
     */
    private val shuts: Double? by lazy {
        Rounds.roundOf(body, face, tolerance.over(body))?.takeUnless {
            it.arc.sweep.isNaN()
        }?.let { if (it.arc.convex) it.closesAt else -it.closesAt }
    }

    /** How far the faces round the face can be made to meet each way, no body checked but one for each change on the way. */
    fun horizons(): ClosedFloatingPointRange<Double> = listOf(-1.0, 1.0).map { sign -> sign * (horizon(sign) ?: 0.0) }.let { it[0]..it[1] }

    /** What each distance tried said: a distance is tried once, a refusal at the end of a range costing a whole search. */
    private val tried = LinkedHashMap<Double, Boolean>()

    private fun moves(distance: Double): Boolean = tried.getOrPut(distance) {
        whileWanted(going)
        MoveWork.travelled += abs(distance)
        outcomeOf { FaceMoves.moved(body, face, distance, tolerance, ready, going) } is Outcome.Done
    }

    /**
     * How far the face goes [sign]'s way before its faces can no longer be made to meet as they lie, without end where
     * they always can: null for a fillet, and where the face does not go the least way so. A chamfer goes as far as
     * its section lets it, whatever its faces come to meet on the way.
     */
    private fun horizon(sign: Double): Double? {
        val cut = chamfer?.let(ChamferMoves::limits)
        return when {
            round -> null
            cut != null -> if (sign < 0.0) -cut.start else cut.endInclusive
            else -> FaceWalk(body, face, sign, tolerance, going, slot).towards(FAR).let { stand ->
                if (stand.arrives) Double.POSITIVE_INFINITY else (stand.done + stand.onward).takeIf { it > RESOLUTION }
            }
        }
    }

    private fun reach(sign: Double): Double {
        val moves = { by: Double -> moves(sign * by) }
        if (!moves(RESOLUTION)) return sign * 0.0
        val stops = passings.map { it * sign }.filter { it > 0.0 }.sorted()
        val turns = { low: Double, high: Double -> turnsBetween(sign, low, high) }
        val (last, first) = bracket(sign, stops, moves)?.let { (good, bad) -> narrowed(stops, good, bad, moves, turns) }
            ?: return sign * Double.POSITIVE_INFINITY
        val whole = round(first / RESOLUTION) * RESOLUTION
        val ends = (stops + whole).filter { it > last && it <= first }.distinct().sortedDescending()
        return sign * (ends.firstOrNull(moves) ?: last)
    }

    /**
     * A distance the face goes [sign]'s way and a further one it does not, or none where it goes on without end: either
     * side of where its faces can no longer be made to meet, where it goes that far. Otherwise the end is sought out
     * from where the face stands. A face with no [stops] ahead is first asked whether it goes [FAR]; one with stops is
     * asked that last, since a move refused far off costs as much as the way is long (a corner of a case's wall pushed
     * in: 32 s refused at a kilometre, 60 ms at 100 mm).
     */
    private fun bracket(sign: Double, stops: List<Double>, moves: (Double) -> Boolean): Pair<Double, Double>? {
        val shut = horizon(sign)?.takeIf { it.isFinite() }
        val past = shut?.let { it + RESOLUTION }
        val stopped = { at: Double -> !unrounds || !moves(at) }
        return when {
            shut != null && past != null && stopped(past) -> if (moves(shut)) shut to past else nearFirst(RESOLUTION, shut, moves)
            stops.isEmpty() -> if (moves(FAR)) null else grown(past ?: RESOLUTION, moves)
            else -> grown(past ?: RESOLUTION, moves).takeUnless { (_, bad) -> bad >= FAR && moves(FAR) }
        }
    }

    /**
     * [good], which the face goes, and [bad], which it does not, with a move tried a little out from [good] first: an
     * end close to where the face stands, as where a move soon opens a pocket into another face, is found in one short
     * move, not by halving down from far off, each move there as slow as the far way is long (regression case 402).
     */
    private fun nearFirst(good: Double, bad: Double, moves: (Double) -> Boolean): Pair<Double, Double> {
        val near = good * NEAR
        return when {
            near >= bad -> good to bad
            moves(near) -> near to bad
            else -> good to near
        }
    }

    /**
     * [good], which the face goes, grown [NEAR] times over while the face goes that far, and the first it does not:
     * the end is sought out from where the face stands rather than halved down to from a kilometre, thirty moves and
     * more for an end a few millimetres off.
     */
    private tailrec fun grown(good: Double, moves: (Double) -> Boolean): Pair<Double, Double> {
        val near = good * NEAR
        return when {
            near >= FAR -> good to FAR
            moves(near) -> grown(near, moves)
            else -> good to near
        }
    }

    /**
     * [good], which the face goes, and [bad], which it does not, brought within [RESOLUTION] of each other: first to
     * the two stretches between [stops] either side of the one the face comes to last, then to either side of that
     * stop, or of where a face [turns] back ([settled]), and by halving wherever neither is where it ends.
     */
    private fun narrowed(
        stops: List<Double>,
        good: Double,
        bad: Double,
        moves: (Double) -> Boolean,
        turns: (Double, Double) -> List<Double>,
    ): Pair<Double, Double> {
        if (bad - good <= RESOLUTION) return good to bad
        val apart = { kept: List<Double>, at: Double -> if (at > kept.last() + RESOLUTION) kept + at else kept }
        val marks = stops.filter { it < bad - RESOLUTION }.fold(listOf(good), apart) + bad
        val middle = { stretch: Int -> between(marks[stretch], marks[stretch + 1]) }
        val gone = lastGone(-1, marks.size - 1) { moves(middle(it)) }
        val last = if (gone < 0) good else middle(gone)
        val first = if (gone + 1 >= marks.size - 1) bad else middle(gone + 1)
        val stop = marks.getOrNull(gone + 1)?.takeIf { gone >= 0 && gone + 1 < marks.size - 1 }
        return stop?.let { about(it, last, first, moves, turns) } ?: settled(last, first, moves, turns)
    }

    /**
     * [last] and [first] brought within [RESOLUTION] of each other: to either side of the furthest point between them
     * where a face [turns] back, as a fillet's arc does at its crest, a stop no edge or corner shows; by halving where
     * none does.
     */
    private fun settled(
        last: Double,
        first: Double,
        moves: (Double) -> Boolean,
        turns: (Double, Double) -> List<Double>,
    ): Pair<Double, Double> = if (first - last <= RESOLUTION) {
        last to first
    } else {
        turns(last, first).maxOrNull()?.let { about(it, last, first, moves, turns) } ?: halved(last, first, moves)
    }

    /**
     * The distances [sign]'s way between [low] and [high] at which the face passes a point where a face of its body turns
     * back along its normal inside that face ([turnsAlong]): asked only of faces whose box reaches between the two.
     */
    private fun turnsBetween(sign: Double, low: Double, high: Double): List<Double> {
        val moved = body.faceNamed(face)?.takeIf { it.surface is Plane } ?: return emptyList()
        val plane = moved.surface as Plane
        val normal = plane.frame.z
        val dir = normal * (sign * if (moved.forward) 1.0 else -1.0)
        val passing = { p: Vec3 -> sign * (if (moved.forward) 1.0 else -1.0) * plane.signedDistance(p) }
        val near = body.facesHoldingWhere { box ->
            val (lo, hi) = box.signedDistanceRange(plane.frame.origin, dir)
            hi > low && lo < high
        }
        MoveRangeWork.turnFacesChecked += near.size
        return near.filter { it.surface !is Plane }
            .flatMap { it.turnsAlong(normal, RESOLUTION / 2, tolerance.over(body)) }
            .map(passing)
            .filter { it > low && it < high }
    }

    /** The last of the stretches after [gone], which the face goes to the middle of, and before [refused], that it [goes] to. */
    private tailrec fun lastGone(gone: Int, refused: Int, goes: (Int) -> Boolean): Int {
        if (refused - gone <= 1) return gone
        val between = (gone + refused) / 2
        return if (goes(between)) lastGone(between, refused, goes) else lastGone(gone, between, goes)
    }

    /** [last] and [first] brought to either side of [stop], where the face ends there, and settled where it does not. */
    private fun about(
        stop: Double,
        last: Double,
        first: Double,
        moves: (Double) -> Boolean,
        turns: (Double, Double) -> List<Double>,
    ): Pair<Double, Double> {
        val (near, far) = (stop - RESOLUTION / 2) to (stop + RESOLUTION / 2)
        return when {
            !moves(near) -> settled(last, near, moves, turns)
            moves(far) -> settled(far, first, moves, turns)
            else -> near to far
        }
    }

    private tailrec fun halved(last: Double, first: Double, moves: (Double) -> Boolean): Pair<Double, Double> {
        if (first - last <= RESOLUTION) return last to first
        val middle = between(last, first)
        return if (moves(middle)) halved(middle, first, moves) else halved(last, middle, moves)
    }

    /**
     * About half way from [low] to [high]: the whole micrometre nearest the middle where one lies between them, so the
     * halving ends on whole micrometres and the whole micrometre [reach] tries last is one already tried.
     */
    private fun between(low: Double, high: Double): Double {
        val middle = (low + high) / 2
        return (round(middle / RESOLUTION) * RESOLUTION).takeIf { it > low && it < high } ?: middle
    }

    private companion object {
        // How far a face's range is looked for, in millimetres: a kilometre.
        const val FAR = 1e6

        // How many times the least move the first move past it goes.
        const val NEAR = 16.0
    }
}
