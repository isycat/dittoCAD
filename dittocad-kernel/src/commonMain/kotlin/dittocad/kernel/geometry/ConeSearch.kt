package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.math.sqrt

// Keep every point within the solver's touch gap of both surfaces. Only the ordinary trace can establish a contact.
internal fun coneSearch(a: Surface, b: Surface, box: Aabb, gap: Double): Aabb? = when {
    a is Cone && b is Pipe -> a.boundsOn(b, box, gap)
    b is Cone && a is Pipe -> b.boundsOn(a, box, gap)
    else -> null
}

private fun Vec3.axial(): Boolean = listOf(x, y, z).count { it == 0.0 } == 2 && largestComponent == 1.0

private fun Cone.boundsOn(pipe: Pipe, box: Aabb, gap: Double): Aabb? {
    val path = pipe.spine as? Ellipse ?: return null
    val y = path.frame.y
    val z = frame.z
    val straight = frame.x.axial() && frame.y.axial() && z.axial()
    val aligned = y.axial() && (y dot z) == 0.0 && (path.frame.x dot y) == 0.0
    if (!straight || !aligned || pipe.varies) return null
    val side = y cross z
    val x = if ((side dot (path.frame.origin - frame.origin)) > 0.0) side else -side
    return ConeSide(this, x, y, z).possible(path, pipe.radius, box, gap)
}

private fun Ellipse.regularOver(radius: Double, ex: SideRange, ez: SideRange): Boolean {
    val axis = (ex * ex + ez * ez).root()
    val small = minOf(axis.low, minor)
    val large = maxOf(axis.high, minor)
    val sized = radius > 0.0 && small > 0.0 && major >= minor
    return sized && (radius * large).nextUp() < (small * small).nextDown()
}

private class ConeSide(private val cone: Cone, private val x: Vec3, private val y: Vec3, private val z: Vec3) {
    private val k = SideRange(cone.slope)
    private val unit = (SideRange(1.0) + k * k).root()
    private val origin = cone.frame.origin

    fun possible(path: Ellipse, radius: Double, box: Aabb, gap: Double): Aabb? {
        val c = path.frame.origin
        val cz = SideRange(c dot z) - SideRange(origin dot z)
        val ex = SideRange(path.major) * SideRange(path.frame.x dot x)
        val ez = SideRange(path.major) * SideRange(path.frame.x dot z)
        val bound = SideRange.range(box.min dot z, box.max dot z)
        val height = bound - SideRange(origin dot z)
        val margin = SideRange(gap) * unit
        val ball = SideRange((radius + gap).nextUp())
        val rho = SideRange(cone.radius) + k * height + margin
        val along = bound - SideRange(c dot z)
        val oneSide = rho.low > margin.high && along.near > ball.high && ez.near > 0.0
        if (!oneSide || !path.regularOver(radius, ex, ez)) return null

        // With the cone and each ball enlarged by the touch gap, rho − x ≤ delta everywhere they can meet.
        val support = SideRange(c dot x) - SideRange(origin dot x) - k * cz - SideRange(cone.radius)
        val excursion = ex - k * ez
        val delta = (ball * unit + SideRange(excursion.far) + margin - support).high
        if (delta < 0.0 || !delta.isFinite()) return null

        // At a meeting y² ≤ (rho − x)(rho + x) ≤ 2 rho delta. The ball misses its supporting point by at most sqrt(2 r delta).
        val side = (SideRange(2.0) * rho * SideRange(delta)).root().high
        val stray = (SideRange(2.0) * ball * SideRange(delta)).root().high
        val ordinate = SideRange(-side, side) + SideRange(-stray, stray) + SideRange(origin dot y) - SideRange(c dot y)
        val sine = ordinate / SideRange(path.minor)
        // The box is more than one ball radius from the centre's level, so only one half of the ellipse can reach it.
        val positive = (ez.low > 0.0) == (along.low > 0.0)
        val cosine = sine.cosine(positive)
        val local = support + excursion * cosine - SideRange(radius) * unit
        val possible = local.high >= 0.0 && local.high.isFinite()
        return if (possible && sameSupport(path, SideRange(radius), ex, ez, positive)) {
            val level = cz + ez * cosine + k * ball / unit + SideRange(-stray, stray)
            val across = SideRange(cone.radius) + k * level + margin - SideRange(0.0, delta)
            world(across, SideRange(-side, side), level, box)
        } else {
            null
        }
    }

    // On the supporting line y is zero. The spine's distance along the cone's unit normal must agree with the ball radius.
    private fun sameSupport(path: Ellipse, r: SideRange, ex: SideRange, ez: SideRange, positive: Boolean): Boolean {
        val c = path.frame.origin
        val sine = (SideRange(origin dot y) - SideRange(c dot y)) / SideRange(path.minor)
        val cosine = sine.cosine(positive)
        val nx = SideRange(1.0) / unit
        val nz = -k / unit
        val dx = SideRange(c dot x) - SideRange(origin dot x) + ex * cosine
        val dz = SideRange(c dot z) - SideRange(origin dot z) + ez * cosine
        val distance = dx * nx + dz * nz - SideRange(cone.radius) * nx
        return (distance - r).holds(0.0)
    }

    private fun world(across: SideRange, side: SideRange, level: SideRange, box: Aabb): Aabb? {
        fun along(axis: Vec3) =
            SideRange(origin dot axis) + across * SideRange(x dot axis) + side * SideRange(y dot axis) + level * SideRange(z dot axis)

        val a = along(Vec3.X)
        val b = along(Vec3.Y)
        val c = along(Vec3.Z)
        val contained = a.within(box.minX, box.maxX) && b.within(box.minY, box.maxY) && c.within(box.minZ, box.maxZ)
        return if (contained) Aabb(a.low, b.low, c.low, a.high, b.high, c.high) else null
    }
}

private class SideRange(val low: Double, val high: Double = low) {
    val far get() = maxOf(-low, high)
    val near get() = maxOf(low, -high)

    fun holds(at: Double) = at in low..high

    fun within(from: Double, to: Double) = from <= low && high <= to && low <= high

    operator fun unaryMinus() = SideRange(-high, -low)

    operator fun plus(other: SideRange) = SideRange((low + other.low).nextDown(), (high + other.high).nextUp())

    operator fun minus(other: SideRange) = this + -other

    operator fun times(other: SideRange): SideRange {
        val a = low * other.low
        val b = low * other.high
        val c = high * other.low
        val d = high * other.high
        return SideRange(minOf(a, b, c, d).nextDown(), maxOf(a, b, c, d).nextUp())
    }

    operator fun div(other: SideRange) = this * SideRange((1.0 / other.high).nextDown(), (1.0 / other.low).nextUp())

    fun root() = SideRange(sqrt(low).nextDown(), sqrt(high).nextUp())

    fun cosine(positive: Boolean): SideRange {
        val magnitude = (SideRange(1.0) - this * this).root()
        return if (positive) magnitude else -magnitude
    }

    companion object {
        fun range(a: Double, b: Double) = SideRange(minOf(a, b), maxOf(a, b))
    }
}
