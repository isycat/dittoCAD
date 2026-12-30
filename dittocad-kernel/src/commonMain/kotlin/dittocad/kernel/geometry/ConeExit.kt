package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

internal class ConeExit private constructor(
    private val plane: Plane,
    private val cone: Cone,
    private val region: Aabb,
    private val branches: Branches,
) {
    private val n = plane.frame.z
    private val axis = if (cone.slope > 0) cone.frame.z else -cone.frame.z
    private val s = abs(cone.slope)
    private val c = axis dot n
    private val lean = axis - n * c
    private val scale = hypot(s, 1.0)
    private val rate = (s / scale) * lean.length
    private val level = abs(c) / scale
    private val separation = rate - level
    private val offset = abs((s / scale) * plane.signedDistance(cone.frame.origin) - c * (cone.radius / scale))
    private val extent = region.max.length + region.min.length + plane.frame.origin.length + cone.frame.origin.length + abs(cone.radius)
    private val rounding = PLACE_ROUNDING * extent
    private val near = region.size.length * SMALLEST_CELL + rounding

    // The squared asymptotic rate is sin²(axis angle) - 1 / (1 + slope²), changing by at most the angle.
    private val spread = sqrt(Tolerance.DEFAULT.angular)

    var complete: IntersectionCurve? = null
        private set

    private var attempted = false

    private fun clear(): Boolean = separation > spread && offset > near

    // A plane clear of the apex cuts the positive nappe in one graph with no touch. Take its usual first seed.
    fun start(box: Aabb, seeds: (Found.Crossing) -> List<Found>): Found.Crossing {
        val cell = Found.Crossing(box)
        if (attempted) return cell
        val found = seeds(cell)
        val seed = found.singleOrNull() as? Found.Seed
        if (seed != null) {
            attempted = true
            complete = branches.prepare(seed)?.takeIf(::covers)
        }
        return Found.Crossing(box) { found }
    }

    private fun covers(curve: IntersectionCurve): Boolean {
        val points = curve.trace.points
        val across = lean.normalized()
        val along = n cross across
        val first = points.first()
        val last = points.last()
        val span = (last - first) dot along
        val way = if (span > 0.0) along else -along
        return abs(span) > near && leaves(first, -way, across) && leaves(last, way, across)
    }

    // On the graph u(v), du/dv = (v / scale) / hypot(offset, root * v) increases to 1 / (scale * root).
    private fun leaves(point: Vec3, way: Vec3, across: Vec3): Boolean {
        val v = (point - cone.frame.origin) dot way
        val root = sqrt(separation * (rate + level))
        val width = offset + abs(v)
        val ahead = (way * hypot(offset, root * v) + across * (v / scale)) / width
        val far = way * root + across / scale
        val margin = spread + Tolerance.DEFAULT.angular / lean.length + near / width
        // Along the projected axis, the cone's signed distance decreases at least at the separation rate.
        val off = abs(plane.signedDistance(point))
        val gap = near + off + (abs(cone.signedDistance(point)) + off + rounding) / separation
        val box = region.grown(gap)
        return leavesWall(point.x, box.minX..box.maxX, ahead.x, far.x, margin) ||
            leavesWall(point.y, box.minY..box.maxY, ahead.y, far.y, margin) ||
            leavesWall(point.z, box.minZ..box.maxZ, ahead.z, far.z, margin)
    }

    // Outside one wall and still moving away at the limiting slope, the branch cannot return to the box.
    private fun leavesWall(at: Double, wall: ClosedFloatingPointRange<Double>, now: Double, end: Double, margin: Double): Boolean =
        (at > wall.endInclusive && minOf(now, end) > margin) || (at < wall.start && maxOf(now, end) < -margin)

    companion object {
        fun of(meeting: Meeting, region: Aabb, branches: Branches): ConeExit? {
            val plane = meeting.first as? Plane ?: meeting.second as? Plane ?: return null
            val cone = meeting.first as? Cone ?: meeting.second as? Cone ?: return null
            return ConeExit(plane, cone, region, branches).takeIf { it.clear() }
        }
    }
}
