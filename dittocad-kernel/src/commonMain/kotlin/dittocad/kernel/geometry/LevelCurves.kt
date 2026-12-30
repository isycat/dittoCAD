package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The curves along which two surfaces lie level with each other, touching without crossing all along, as a chamfer's
 * cone and the eased band that runs smoothly on from it along one of its lines do, each moved in by one distance. A
 * search in cells cannot tell such a curve from a crossing but in cells as small as cells go, all along it: the
 * curve is found once, from the first cell it lies level in, and followed, and every cell that lies level with the
 * other surface along it is taken as holding it and no crossing ([Cover]).
 *
 * At a point of such a curve the second surface's distance, taken over the first, is nothing and has no slope; it
 * bends one way across the curve and not at all along it. A point beside the curve is brought onto it by Newton's steps
 * along the way the distance bends, which leave it where it stays level along the other. The curve is followed along
 * that way in steps a share of the radius the more sharply bent surface turns on, each brought back onto the curve, and
 * it ends where the surfaces part, where it leaves the region, at a point either surface closes to that lies on the
 * other, as a cone's apex, or back where it began.
 */
internal class LevelCurves(
    meeting: Meeting,
    region: Aabb,
    private val gap: Double,
    private val levelWithin: Double,
    private val closings: List<Vec3>,
) {
    private val a = meeting.first
    private val b = meeting.second

    /** The surface drawn over its own parameters, where one is: a patch of it gives its centre's ([found]). */
    private val drawn = meeting.drawn?.second
    private val size = region.size.length
    private val bounds = Aabb(region.min - Vec3(size, size, size) * MARGIN, region.max + Vec3(size, size, size) * MARGIN)
    private val traces = ArrayList<Trace>()

    val curves: List<IntersectionCurve> get() = traces.map { IntersectionCurve(a, b, it) }

    /** Whether a curve followed already passes within [reach] of [p]. */
    fun passes(p: Vec3, reach: Double): Boolean = traces.any { it.passes(p, reach + it.errorBound) }

    /**
     * Whether a cell about [centre] of [reach], in which the surfaces lie level with each other all over, holds nothing
     * but where they touch: they lie on each other there, bending alike every way, as a flat chamfer and the band that
     * eases on from it do along the flat stretch the band's surface runs on over; or they bend alike along one way and
     * apart across it by less than [levelWithin] over the cell, so no crossing is told apart there; or the point
     * Newton's steps from its centre come to is one of a curve followed already, or lies in the cell on a curve
     * followed now from it. A cell where they bend apart every way, about a point they touch at alone, is left to the
     * search, which finds that point ([touchesAmong]). A patch of the drawn surface gives its centre's parameters,
     * [near]: the points beside it on that surface are found from there and not searched for over the whole surface.
     */
    fun found(centre: Vec3, reach: Double, near: Vec2? = null): Boolean {
        near?.let { located(centre, it) }
        val foot = a.point(a.parameters(centre))
        near?.let { located(foot, it) }
        val there = Level(foot)
        return when {
            there.lying -> true
            !there.osculating -> false
            abs(there.bend) * reach * reach <= levelWithin -> true
            else -> settled(foot)?.let { point -> passes(point, reach) || followedFrom(point, centre, reach) } == true
        }
    }

    /**
     * Finds the parameters of [p], which lies level with the drawn surface, on it from [near], so asked for next they are
     * not searched for: as many as a patch's every point are asked thousands of times along the surfaces where they lie level.
     */
    private fun located(p: Vec3, near: Vec2) {
        when (val surface = drawn) {
            is OffsetSurface -> surface.parametersNear(p, near, levelWithin)
            is BSplineSurface -> surface.parametersNear(p, near, levelWithin)
            else -> Unit
        }
    }

    /** Whether the curve through [point], come to from a cell about [centre] of [reach], lies in the cell and is followed now. */
    private fun followedFrom(point: Vec3, centre: Vec3, reach: Double): Boolean {
        val level = Level(point)
        val near = point.distanceTo(centre) <= reach * NEAR_CELL && level.osculating
        val trace = if (near) follow(point, level.way) else null
        trace?.let { traces += it }
        return trace != null
    }

    /** The point of the curve Newton's steps across it come to from [start], a point of the first surface; null where none settles. */
    private fun settled(start: Vec3): Vec3? {
        var point = start
        repeat(SETTLE_STEPS) {
            val level = Level(point)
            val next = point - level.across * level.slope
            if (next.isFinite) point = a.point(a.parameters(next))
        }
        val level = Level(point)
        return point.takeIf { abs(b.signedDistance(it)) <= gap && abs(level.slope) <= gap }
    }

    /** The curve through [start] followed both ways along [way], or once round where it closes; null where it goes no way. */
    private fun follow(start: Vec3, way: Vec3): Trace? {
        val forward = walk(start, way)
        if (forward.closed) return trace(forward.points, forward.tangents, true)
        val backward = walk(start, -way)
        val points = backward.points.drop(1).asReversed() + forward.points
        return if (points.size < 2) null else trace(points, backward.tangents.drop(1).asReversed().map { -it } + forward.tangents, false)
    }

    private class Walk(val points: List<Vec3>, val tangents: List<Vec3>, val closed: Boolean)

    private fun walk(start: Vec3, way: Vec3): Walk {
        val points = arrayListOf(start)
        val tangents = arrayListOf(way)
        var currentLevel = Level(start)
        var end: Walk? = null
        var steps = 0
        while (end == null && steps < MAX_STEPS) {
            stillWanted()
            val (nextLevel, done) = advanceWalk(points, tangents, start, currentLevel)
            currentLevel = nextLevel
            end = done
            steps++
        }
        return end ?: Walk(points, tangents, false)
    }

    private fun advanceWalk(points: MutableList<Vec3>, tangents: MutableList<Vec3>, start: Vec3, currentLevel: Level): Pair<Level, Walk?> {
        val here = points.last()
        val heading = tangents.last()
        val length = minOf(currentLevel.reach * STEP_SHARE, size * LONGEST_STEP)
        val closing = closingAhead(here, heading, length)
        val back = points.size >= MIN_LOOP_STEPS && start.distanceTo(here) <= length && ((start - here) dot heading) > 0.0
        return when {
            closing != null -> currentLevel to Walk(points + closing, tangents + (closing - here).normalized(), false)
            back -> currentLevel to Walk(points, tangents, true)
            else -> stepForward(points, tangents, currentLevel, stepped(here, heading, length), heading)
        }
    }

    private fun stepForward(
        points: MutableList<Vec3>,
        tangents: MutableList<Vec3>,
        currentLevel: Level,
        next: Vec3?,
        heading: Vec3,
    ): Pair<Level, Walk?> {
        if (next == null) return currentLevel to Walk(points, tangents, false)
        points += next
        val nextLevel = Level(next)
        val nextWay = nextLevel.way
        tangents += if ((nextWay dot heading) < 0.0) -nextWay else nextWay
        return nextLevel to if (bounds.contains(next)) null else Walk(points, tangents, false)
    }

    private fun closingAhead(here: Vec3, heading: Vec3, length: Double): Vec3? =
        closings.firstOrNull { (it - here).let { off -> off.length <= length && (off dot heading) > 0.0 } }

    /**
     * The point of the curve a step of [length] ahead of [here] along [heading], halved until it settles near where it
     * was aimed and the curve has not turned past [PIECE_TURN] over it; null where none does: the surfaces part there.
     */
    private fun stepped(here: Vec3, heading: Vec3, length: Double): Vec3? =
        generateSequence(length) { it / 2 }.takeWhile { it >= size * SHORTEST_STEP }.firstNotNullOfOrNull { step ->
            settled(a.point(a.parameters(here + heading * step)))?.takeIf { next ->
                val chord = next - here
                chord.length in step * NEAREST_SHARE..step / NEAREST_SHARE &&
                    acos((chord.normalized() dot heading).coerceIn(-1.0, 1.0)) <= PIECE_TURN
            }
        }

    /** A trace through [points], each piece's bend measured from how far its tangents turn over its chord, [MEASURED] times over. */
    private fun trace(points: List<Vec3>, tangents: List<Vec3>, closed: Boolean): Trace {
        val ends = points.indices.toList().let { if (closed) it else it.dropLast(1) }
        val curvatures = ends.map { i ->
            val j = (i + 1) % points.size
            val turn = acos((tangents[i] dot tangents[j]).coerceIn(-1.0, 1.0))
            MEASURED * turn / maxOf(points[i].distanceTo(points[j]), Double.MIN_VALUE)
        }
        return Trace(points, tangents, closed, curvatures)
    }

    /**
     * The second surface's distance taken over the first about [point], in the first's tangent plane there: its slope
     * along the way it bends most, [across], over how much it bends that way, [bend], is the Newton step onto the
     * curve; the way it bends least, [way], is the curve's; and [osculating] says it bends no measurable amount that way.
     */
    private inner class Level(point: Vec3) {
        private val normal = a.gradient(point).normalized()
        private val first = normal.anyPerpendicular()
        private val second = normal cross first
        private val gradient = b.gradient(point)
        private val hessian = b.hessian(point) + a.hessian(point) * -(gradient dot normal)
        private val h11 = hessian.form(first)
        private val h12 = first dot (hessian * second)
        private val h22 = hessian.form(second)
        private val mean = (h11 + h22) / 2
        private val spread = sqrt(((h11 - h22) / 2) * ((h11 - h22) / 2) + h12 * h12)
        private val angle = atan2(2 * h12, h11 - h22) / 2
        private val cosAngle = cos(angle)
        private val sinAngle = sin(angle)
        private val high = first * cosAngle + second * sinAngle
        private val low = second * cosAngle - first * sinAngle
        private val steep = abs(mean + spread) >= abs(mean - spread)

        val across: Vec3 = if (steep) high else low
        val way: Vec3 = if (steep) low else high
        val bend: Double = if (steep) mean + spread else mean - spread
        private val flat: Double = if (steep) mean - spread else mean + spread
        val slope: Double = (gradient dot across) / bend
        val osculating: Boolean = abs(flat) <= OSCULATING * abs(bend)

        /** How sharply the more sharply bent surface bends at the point. */
        private val sharpest = maxOf(a.curvatureBound(point, 0.0), b.curvatureBound(point, 0.0))

        /** Whether the distance bends no measurable amount either way: the surfaces lie on each other there, as one surface does. */
        val lying: Boolean = abs(bend) <= OSCULATING * maxOf(sharpest, 1.0 / size)

        /** The radius the more sharply bent surface turns on at the point. */
        val reach: Double = if (sharpest > 0.0) 1.0 / sharpest else Double.POSITIVE_INFINITY
    }

    private companion object {
        /** How far out of the region, as a share of its size, a curve is followed: as far as the walks of crossing curves go. */
        const val MARGIN = 0.02
        const val SETTLE_STEPS = 8
        const val MAX_STEPS = 20_000
        const val MIN_LOOP_STEPS = 3

        /** How many times its reach from a cell's centre the point of the curve found beside it may lie. */
        const val NEAR_CELL = 2.0

        /** A step's length as a share of the radius the more sharply bent surface turns on. */
        const val STEP_SHARE = 0.05

        /** The longest and the shortest step, as shares of the region's size. */
        const val LONGEST_STEP = 0.05
        const val SHORTEST_STEP = 1e-9

        /** How near the length it was aimed at a step must settle: no shorter than this share of it, nor longer than its reciprocal. */
        const val NEAREST_SHARE = 0.5

        /** The most the curve may turn over one step, in radians. */
        const val PIECE_TURN = 0.2

        /** How many times its measured bend a piece is taken to bend at most. */
        const val MEASURED = 2.0

        /** How small the distance's bend along the curve is, as a share of its bend across it, for the surfaces to lie level along it. */
        const val OSCULATING = 1e-6
    }
}
