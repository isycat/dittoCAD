package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * The parabola through [start] and [end] that runs there towards [control]: (1 − t)² start + 2t(1 − t) control + t² end,
 * from t = 0 at [start] to 1 at [end], running on beyond both. It lies in the plane of its three points and joins two
 * straight lines through [control] smoothly.
 */
data class Parabola(val start: Vec3, val control: Vec3, val end: Vec3) : Curve {
    override val period: Double? get() = null

    /** The velocity at t = 0. */
    private val leg = (control - start) * 2.0

    /** The constant acceleration. */
    val bend: Vec3 = (start - control * 2.0 + end) * 2.0

    override fun point(t: Double): Vec3 = at(t, ::Vec3)

    override fun pointInto(t: Double, into: DoubleArray) = at(t) { x, y, z -> into.put(x, y, z) }

    private inline fun <R> at(t: Double, made: (Double, Double, Double) -> R): R {
        val halfT2 = t * t / 2.0
        return made(
            start.x + leg.x * t + bend.x * halfT2,
            start.y + leg.y * t + bend.y * halfT2,
            start.z + leg.z * t + bend.z * halfT2,
        )
    }

    override fun derivative(t: Double): Vec3 = Vec3(leg.x + bend.x * t, leg.y + bend.y * t, leg.z + bend.z * t)

    /** The real root of the cubic (B(t) − p)·B′(t) = 0 nearest [p]. */
    override fun parameter(p: Vec3): Double {
        val ox = start.x - p.x
        val oy = start.y - p.y
        val oz = start.z - p.z
        val cubic = (bend dot bend) / 2.0
        val square = 1.5 * (leg dot bend)
        val legSq = leg dot leg
        val linear = (ox * bend.x + oy * bend.y + oz * bend.z) + legSq
        val constant = ox * leg.x + oy * leg.y + oz * leg.z
        if (abs(cubic) <= DEGENERATE * legSq) return -constant / linear
        val roots = parabolaRootsScratch.get()
        val count = cubicRootsInto(square / cubic, linear / cubic, constant / cubic, roots)
        var best = roots[0]
        var bestDist = distanceAt(best, p)
        for (i in 1 until count) {
            val candidate = roots[i]
            val dist = distanceAt(candidate, p)
            if (dist < bestDist) {
                bestDist = dist
                best = candidate
            }
        }
        return best
    }

    private fun distanceAt(t: Double, p: Vec3): Double = at(t) { x, y, z ->
        val dx = x - p.x
        val dy = y - p.y
        val dz = z - p.z
        sqrt(dx * dx + dy * dy + dz * dz)
    }

    override fun transformed(transform: Transform) = Parabola(transform.point(start), transform.point(control), transform.point(end))

    /** Where the velocity is square to [axis]: the velocity is linear in t, so at one parameter at most. */
    override fun extremes(axis: Vec3): List<Double> {
        val rate = bend dot axis
        return if (rate == 0.0) emptyList() else listOf(-(leg dot axis) / rate)
    }

    /**
     * The least and the greatest parameter at which the parabola lies in [box], as far as [margin] out of it: null where
     * it passes it by. Along each axis its coordinate is a quadratic in t, so it enters and leaves each slab of the box
     * at the roots of two quadratics; between consecutive ones it lies in the box all along or nowhere, as its middle
     * does: the roots themselves lie on the box's sides, in or out of it by how they round.
     */
    fun spanWithin(box: Aabb, margin: Double): Pair<Double, Double>? {
        val breaks = parabolaBreaksScratch.get()
        var count = addQuadraticRoots(bend.x / 2.0, leg.x, start.x - (box.minX - margin), breaks, 0)
        count = addQuadraticRoots(bend.x / 2.0, leg.x, start.x - (box.maxX + margin), breaks, count)
        count = addQuadraticRoots(bend.y / 2.0, leg.y, start.y - (box.minY - margin), breaks, count)
        count = addQuadraticRoots(bend.y / 2.0, leg.y, start.y - (box.maxY + margin), breaks, count)
        count = addQuadraticRoots(bend.z / 2.0, leg.z, start.z - (box.minZ - margin), breaks, count)
        count = addQuadraticRoots(bend.z / 2.0, leg.z, start.z - (box.maxZ + margin), breaks, count)
        if (count < 2) return null
        sortSmall(breaks, count)
        var low = Double.POSITIVE_INFINITY
        var high = Double.NEGATIVE_INFINITY
        for (i in 0 until count - 1) {
            val a = breaks[i]
            val b = breaks[i + 1]
            if (a == b) continue
            val inside = at((a + b) / 2.0) { x, y, z -> boxContains(box, x, y, z, margin) }
            if (inside) {
                if (a < low) low = a
                if (b > high) high = b
            }
        }
        return if (low <= high) low to high else null
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other is Parabola &&
        control.distanceTo(other.control) <= tolerance.linear &&
        (
            (start.distanceTo(other.start) <= tolerance.linear && end.distanceTo(other.end) <= tolerance.linear) ||
                (start.distanceTo(other.end) <= tolerance.linear && end.distanceTo(other.start) <= tolerance.linear)
            )

    /** The parabola bends most at its vertex, where its speed is least. */
    internal val curvatureBound: Double get() = curvatureOver(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY)

    /** The most it bends over the parameters from [from] to [to]: where its speed is least, nearest its vertex. */
    internal fun curvatureOver(from: Double, to: Double): Double {
        if (bend.length == 0.0) return 0.0
        val slowest = (-(leg dot bend) / (bend dot bend)).coerceIn(minOf(from, to), maxOf(from, to))
        val least = derivative(slowest).length
        return (leg cross bend).length / (least * least * least)
    }

    /** The most it bends where it lies within [within] of [p], along each axis; not at all where it passes by. */
    internal fun curvatureNear(p: Vec3, within: Double): Double =
        spanWithin(Aabb(p, p), within)?.let { (from, to) -> curvatureOver(from, to) } ?: 0.0

    private companion object {
        const val DEGENERATE = 1e-24
    }
}

/** The real roots of t³ + a t² + b t + c, written into [out], returning how many were found. */
internal fun cubicRootsInto(a: Double, b: Double, c: Double, out: DoubleArray): Int {
    val shift = a / 3.0
    val p = b - a * a / 3.0
    val q = 2.0 * a * a * a / 27.0 - a * b / 3.0 + c
    val discriminant = q * q / 4.0 + p * p * p / 27.0
    return if (p == 0.0) {
        out[0] = cbrt(-q) - shift
        1
    } else if (discriminant > 0.0) {
        val root = sqrt(discriminant)
        out[0] = cbrt(-q / 2.0 + root) + cbrt(-q / 2.0 - root) - shift
        1
    } else {
        val radius = 2.0 * sqrt(-p / 3.0)
        val angle = acos((3.0 * q / (p * radius)).coerceIn(-1.0, 1.0)) / 3.0
        for (i in 0 until ROOTS) out[i] = radius * cos(angle - 2.0 * PI * i / ROOTS) - shift
        ROOTS
    }
}

/** The real roots of t³ + a t² + b t + c, by the trigonometric method where there are three and Cardano's where there is one. */
internal fun cubicRoots(a: Double, b: Double, c: Double): List<Double> {
    val out = DoubleArray(ROOTS)
    return when (cubicRootsInto(a, b, c, out)) {
        1 -> listOf(out[0])
        else -> listOf(out[0], out[1], out[2])
    }
}

private fun addQuadraticRoots(a: Double, b: Double, c: Double, out: DoubleArray, start: Int): Int {
    var count = start
    if (a == 0.0) {
        if (b != 0.0) out[count++] = -c / b
        return count
    }
    val four = 4.0
    val discriminant = b * b - four * a * c
    if (discriminant < 0.0) return count
    val far = (-b - (if (b < 0.0) -1.0 else 1.0) * sqrt(discriminant)) / (2.0 * a)
    out[count++] = far
    if (far != 0.0) out[count++] = c / (a * far)
    return count
}

private fun sortSmall(values: DoubleArray, count: Int) {
    for (i in 1 until count) {
        val key = values[i]
        var j = i - 1
        while (j >= 0 && values[j] > key) {
            values[j + 1] = values[j]
            j--
        }
        values[j + 1] = key
    }
}

private fun boxContains(box: Aabb, x: Double, y: Double, z: Double, margin: Double): Boolean {
    val inX = x >= box.minX - margin && x <= box.maxX + margin
    val inY = y >= box.minY - margin && y <= box.maxY + margin
    val inZ = z >= box.minZ - margin && z <= box.maxZ + margin
    return inX && inY && inZ
}

private val parabolaRootsScratch = perThread { DoubleArray(ROOTS) }
private val parabolaBreaksScratch = perThread { DoubleArray(2 * 2 * ROOTS) }

/** A cubic has three roots where its discriminant allows. */
private const val ROOTS = 3
