package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sign

internal fun coneSection(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb?): SurfaceIntersection.Curves? {
    val cone = a as? Cone ?: b as? Cone ?: return null
    val strip = a as? BSplineSurface ?: b as? BSplineSurface ?: return null
    val fit = minOf(tolerance.linear, Tolerance.DEFAULT.linear)
    val d = strip.generator(cone, fit, tolerance.angular) ?: return null
    return ConeSection(cone, d, fit).meeting(strip, region)
}

private fun BSplineSurface.generator(cone: Cone, fit: Double, angular: Double): Vec3? {
    if (degreeV != 1 || net.first().size != 2) return null
    if (knotsV[1] != knotsV.first() || knotsV[2] != knotsV.last()) return null
    val step = net.first().last() - net.first().first()
    val rise = abs(cone.slope * (cone.frame.z dot step))
    val limit = minOf(fit, angular * step.length)
    val across = (cone.frame.z cross step).length
    if (minOf(across, rise) <= fit || abs(across - rise) > limit) return null
    return step.takeIf {
        weights?.any { row -> row.first() != row.last() } != true && net.all { row -> (row.last() - row.first() - step).length <= limit }
    }
}

private class ConeSection(private val cone: Cone, private val step: Vec3, private val fit: Double) {
    private val z = cone.frame.z
    private val rise = cone.slope * (step dot z)
    private val x = (step - z * (step dot z)).normalized() * sign(rise)
    private val y = z cross x
    private val origin = cone.frame.origin

    private fun radius(p: Vec3) = cone.radius + cone.slope * (p dot z)

    // Along a generator x and the radius grow alike, so (x - r)(x + r) + y² is linear in the sweep parameter.
    private fun share(strip: BSplineSurface): Double? {
        val p = listOf(strip.net.first(), strip.net.last()).map { it.first() - origin }.maxBy { radius(it) - (it dot x) }
        val r = radius(p)
        val gap = r - (p dot x)
        if (gap <= fit) return null
        val t = ((p dot y) * (p dot y) / gap - (p dot x) - r) / (2 * rise)
        return t.takeIf { it in 0.0..1.0 }
    }

    fun meeting(strip: BSplineSurface, region: Aabb?): SurfaceIntersection.Curves? {
        val t = share(strip) ?: return null
        val spans = strip.bezierPatches ?: return null
        val pieces = spans.map { row -> row.single().map { it.first().between(it.last(), t).movedBy { p -> p - origin } } }
        // The radius is affine, so either the search box or the strip can keep the meeting clear of the apex.
        val positive = region?.corners?.all { radius(it - origin) > fit } == true
        val fall = if (positive) 0.0 else maxOf(t * rise, (t - 1.0) * rise)
        if (!pieces.all { onCone(it, fall) }) return null
        val hits = contacts(pieces) ?: return null
        val points = strip.net.map { it.first() + (it.last() - it.first()) * t }
        val section = BSplineCurve(strip.degreeU, strip.knotsU, points, strip.weights?.map { it.first() })
        return curves(section, hits)
    }

    private fun curves(section: BSplineCurve, hits: List<Vec3>): SurfaceIntersection.Curves? {
        if (hits.isEmpty()) return SurfaceIntersection.Curves(listOf(section))
        val line = Line(hits.first(), step.normalized())
        val off = hits.any { abs((it - origin) dot y) > fit || ((it - line.origin) cross line.direction).length > fit }
        if (off) return null
        return SurfaceIntersection.Curves(listOf(section, line), hits, listOf(line))
    }

    // Bound the squared radial error on the whole span by its weighted Bernstein coefficients.
    private fun onCone(piece: List<Homogeneous>, fall: Double): Boolean {
        val least = piece.minOf { radius(it.point) }
        if (least <= fit + fall) return false
        val weight = piece.minOf { it.w }
        val bound = fit * least * weight * weight
        val values = product(piece.map { listOf(it) }) { a, b ->
            val p = a.point
            val q = b.point
            val radial = (p dot x) * (q dot x) + (p dot y) * (q dot y)
            (radial - radius(p) * radius(q)) * a.w * b.w
        }
        return values.all { abs(it.single()) <= bound }
    }

    // Only at x = r, y = 0 does the whole straight ruling touch. One sign variation isolates a single interior root.
    private fun contacts(pieces: List<List<Homogeneous>>): List<Vec3>? = pieces.mapNotNull { piece ->
        val signs = piece.map { sign(it.point dot y) }.filter { it != 0.0 }
        if (signs.isEmpty() || signs.zipWithNext().count { it.first != it.second } > 1) return null
        val low = piece.first().point dot y
        val high = piece.last().point dot y
        val p = when {
            sign(low) * sign(high) < 0.0 -> bisect(piece, 0.0, 1.0, sign(low))
            signs.any { it != signs.first() } -> return null
            low == 0.0 && high == 0.0 -> return null
            low == 0.0 -> piece.first().point
            high == 0.0 -> piece.last().point
            else -> null
        }
        p?.takeIf { (it dot x) > 0.0 }?.plus(origin)
    }.distinct()

    private tailrec fun bisect(piece: List<Homogeneous>, low: Double, high: Double, side: Double): Vec3 {
        val t = (low + high) / 2
        val p = piece.indices.drop(1).fold(piece) { row, _ -> row.zipWithNext { a, b -> a.between(b, t) } }.single().point
        return when {
            (p dot y) == 0.0 || t == low || t == high -> p
            sign(p dot y) == side -> bisect(piece, t, high, side)
            else -> bisect(piece, low, t, side)
        }
    }
}
