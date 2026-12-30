package dittocad.kernel.geometry

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Where a loop of the curve two tubes meet on must cross a face of the first, [side], when their spines lie in one
 * plane: the lines of its parameters where the tube passes through that plane, its equators.
 *
 * A point of the first tube lies on the second where G, its squared distance from the first spine less its squared
 * distance from the second's, is the radii's squares' difference ([TubePair]). G's gradient is twice the step from the
 * first spine's nearest point to the second's, both in the plane, so it lies along the plane. A loop of the curve on the
 * first tube that does not wrap round it bounds a disc there, within the stretch of the spine its own points' nearest
 * points span, inside which G, the same all round the loop, is greatest or least, where its gradient is square to the
 * tube: along the plane, so the tube's normal is too, and the point is on an equator, unless the gradient is nothing
 * there. Each equator runs the length of the tube, so it crosses the loop. That holds where G is smooth over the disc:
 * over a stretch of the first spine whose tube's points each have one nearest point on the second spine
 * ([TubePair.Tube.nearest]), proven span by span. G's gradient is nothing only where both nearest points are one, a
 * point of both spines, about which the point lies at the first radius: there G is the second radius's square less the
 * first's. Tubes of one radius, as two fillets of one size are, have G nothing there, never greatest or least within a
 * loop; of two radii the stretch's spine must keep off the other spine too, which a point's distance from a curve,
 * changing no faster than the point moves, proves.
 *
 * Null where the spines do not lie in one plane, the side's equators are not lines of its parameters, its spine's speed
 * is not known in closed form, or the stretch is not proven so.
 */
internal fun equatorsWhereLoopsCross(side: FaceSide, against: FaceSide): List<Pair<Vec2, Vec2>>? {
    val tube = TubePair.tube(side.surface) ?: return null
    val other = TubePair.tube(against.surface) ?: return null
    val plane = spinePlane(tube) ?: spinePlane(other) ?: return null
    if (!liesIn(tube, plane) || !liesIn(other, plane)) return null
    val (lines, whole) = equators(side, plane.second) ?: return null
    val stretch = reaching(tube, whole, against) ?: return emptyList()
    return lines.takeIf { stretchProven(tube, other, stretch, apart = tube.radius != other.radius) }
}

/** A point of the plane a spine lies in and its unit normal, where the spine is a circle, an ellipse or a traced curve on a plane. */
private fun spinePlane(tube: TubePair.Tube): Pair<Vec3, Vec3>? = when (val spine = tube.spine) {
    is Circle -> planeOf(spine.frame)
    is Ellipse -> planeOf(spine.frame)
    is IntersectionCurve -> listOf(spine.first, spine.second).filterIsInstance<Plane>().firstOrNull()?.frame?.let(::planeOf)
    else -> null
}

/** The plane of [frame]'s x and y: its origin and unit normal. */
private fun planeOf(frame: Frame): Pair<Vec3, Vec3> = frame.origin to frame.z.normalized()

/** Whether [tube]'s spine lies in [plane], as nearly as its numbers are written: its own plane is it, or a line runs along it. */
private fun liesIn(tube: TubePair.Tube, plane: Pair<Vec3, Vec3>): Boolean {
    val (at, normal) = plane
    val scale = 1.0 + at.largestComponent
    val on = { p: Vec3 -> abs((p - at) dot normal) <= WRITTEN * (scale + p.largestComponent) }
    return when (val spine = tube.spine) {
        is Line -> abs(spine.direction.normalized() dot normal) <= WRITTEN && on(spine.origin)
        else -> spinePlane(tube)?.let { (origin, own) -> (own cross normal).length <= WRITTEN && on(origin) } == true
    }
}

/**
 * The equators of [side]'s surface, a tube whose spine lies in the plane square to [normal], as lines of its parameters
 * within its box, and the stretch of the spine's parameter the box spans: a cylinder about an axis along the plane, a
 * torus about an axis square to it, or a pipe whose ball rolls on a plane along it or on a cylinder about an axis
 * square to it, where the direction its angle is measured from keeps square to the plane or along it.
 */
private fun equators(side: FaceSide, normal: Vec3): Pair<List<Pair<Vec2, Vec2>>, ClosedFloatingPointRange<Double>>? {
    val (low, high) = side.low to side.high
    val along = { angles: List<Double> -> angles.flatMap { inRange(it, low.x, high.x) }.map { Vec2(it, low.y) to Vec2(it, high.y) } }
    val round = { angles: List<Double> -> angles.flatMap { inRange(it, low.y, high.y) }.map { Vec2(low.x, it) to Vec2(high.x, it) } }
    return when (val surface = side.surface) {
        is Cylinder -> {
            val (x, y, z) = Triple(surface.frame.x, surface.frame.y, surface.frame.z)
            if (abs(z.normalized() dot normal) > WRITTEN) return null
            val first = atan2(-(x dot normal), y dot normal)
            along(listOf(first, first + PI)) to low.y..high.y
        }
        is Torus -> {
            if ((surface.frame.z.normalized() cross normal).length > WRITTEN) return null
            round(listOf(0.0, PI)) to low.x..high.x
        }
        is Pipe -> rolledOn(surface.reference, normal)?.let { round(it) to low.x..high.x }
        else -> null
    }
}

/**
 * The angles round a pipe whose spine lies in the plane square to [normal] at which it passes through that plane, where
 * the direction its angle is measured from, towards [reference], keeps square to the plane or along it: a plane along
 * the spine's, or a cylinder about an axis square to it.
 */
private fun rolledOn(reference: Surface, normal: Vec3): List<Double>? = when (reference) {
    is Plane -> listOf(HALF_PI, -HALF_PI).takeIf { (reference.frame.z.normalized() cross normal).length <= WRITTEN }
    is Cylinder -> listOf(0.0, PI).takeIf { (reference.frame.z.normalized() cross normal).length <= WRITTEN }
    else -> null
}

/**
 * The part of [stretch] of [tube]'s spine whose tube may reach [against]'s face: a loop inside both faces lies there,
 * and the disc it bounds over it. All of it but along a line, whose points within the radius of the face's box lie
 * within the radius of the box's corners' span along it. Null where nothing of it may.
 */
private fun reaching(tube: TubePair.Tube, stretch: ClosedFloatingPointRange<Double>, against: FaceSide): ClosedFloatingPointRange<Double>? {
    val line = tube.spine as? Line ?: return stretch
    val box = against.extent
    val x0 = (box.minX - line.origin.x) * line.direction.x
    val x1 = (box.maxX - line.origin.x) * line.direction.x
    val y0 = (box.minY - line.origin.y) * line.direction.y
    val y1 = (box.maxY - line.origin.y) * line.direction.y
    val z0 = (box.minZ - line.origin.z) * line.direction.z
    val z1 = (box.maxZ - line.origin.z) * line.direction.z
    val lo = min(x0, x1) + min(y0, y1) + min(z0, z1)
    val hi = max(x0, x1) + max(y0, y1) + max(z0, z1)
    val speed = line.direction.length
    val from = max(stretch.start, lo - tube.radius / speed)
    val to = min(stretch.endInclusive, hi + tube.radius / speed)
    return (from..to).takeIf { from <= to }
}

/** The angles [angle] turns to, by whole turns, within [from] to [to]. */
private fun inRange(angle: Double, from: Double, to: Double): List<Double> {
    val turn = 2 * PI
    val first = ceil((from - angle) / turn).toInt()
    val last = floor((to - angle) / turn).toInt()
    return (first..last).map { angle + it * turn }
}

/**
 * Whether over [stretch] of [tube]'s spine each span, halved till it is, either keeps further from [other]'s spine than
 * both radii together, so no point of both tubes lies about it, or has every point of the tube about it read by
 * [TubePair.Tube.nearest], one nearest point on the other spine each, and where [apart] is asked, keeps off that spine:
 * the distance at its middle more than half the arc it runs. A loop's points lie about every point of the stretch
 * between its ends, so the disc it bounds lies about spans of the second kind only. A point's distance from a curve
 * changes no faster than the point moves.
 */
private fun stretchProven(tube: TubePair.Tube, other: TubePair.Tube, stretch: ClosedFloatingPointRange<Double>, apart: Boolean): Boolean {
    val fastest = when (val spine = tube.spine) {
        is Line -> spine.direction.length
        is Circle -> spine.radius
        is Ellipse -> max(spine.major, spine.minor)
        else -> return false
    }
    val reach = tube.radius + other.radius
    val excess = LinkedHashMap<Double, Double>()
    val beyond = { t: Double ->
        excess.getOrPut(t) { tube.spine.point(t).let { p -> p.distanceTo(other.spine.point(other.spine.parameter(p))) - reach } }
    }
    var stackFrom = DoubleArray(16)
    var stackTo = DoubleArray(16)
    var top = 0
    stackFrom[top] = stretch.start
    stackTo[top] = stretch.endInclusive
    top++
    var spans = 0
    while (top > 0) {
        top--
        val from = stackFrom[top]
        val to = stackTo[top]
        TracingWork.spacingSpans += 1
        val middle = (from + to) * HALF
        val arc = fastest * (to - from)
        val f0 = beyond(from)
        val f1 = beyond(to)
        val clear = f0 > 0.0 && f1 > 0.0 && f0 + f1 > arc
        val near = if (clear) null else other.nearest(tube.spine.point(middle), arc * HALF + tube.radius)
        val read = near != null && (!apart || near.squared > arc * arc * QUARTER)
        if (!clear && !read) {
            if (++spans > MOST_SPANS) return false
            if (top + 2 > stackFrom.size) {
                stackFrom = stackFrom.copyOf(stackFrom.size * 2)
                stackTo = stackTo.copyOf(stackTo.size * 2)
            }
            stackFrom[top] = middle
            stackTo[top] = to
            top++
            stackFrom[top] = from
            stackTo[top] = middle
            top++
        }
    }
    return true
}

/** How nearly a spine is taken to lie in a plane: as nearly as its numbers are written, relative to their size. */
private const val WRITTEN = 1e-12
private const val HALF = 0.5
private const val QUARTER = 0.25
private const val HALF_PI = PI / 2

/** The most spans a stretch is halved into before it is given up as not proven. */
private const val MOST_SPANS = 1 shl 13
