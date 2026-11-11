package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One side of a [SetbackPatch]: [curve] from [from] to [to], and the unit direction the patch leaves it in, square to it
 * in the tangent plane of the surface the patch meets there, so the patch meets that surface without a crease.
 */
sealed interface PatchSide {
    val curve: Curve
    val from: Double
    val to: Double

    /** The direction into the patch at [t] on the curve, and its rate of change with [t]. */
    fun across(t: Double): Pair<Vec3, Vec3>

    /** The curve's second derivative at [t]. */
    fun bending(t: Double): Vec3

    fun transformed(transform: Transform): PatchSide

    /** The side run from its other end. */
    fun reversed(): PatchSide
}

/**
 * A circle of latitude on a cone or cylinder whose axis is the circle's own: its radius grows by [slope] along the axis,
 * so the rulings through the circle run along the axis tilted out by [slope]; the patch leaves along them, towards the
 * end [sign] gives (1 along the axis, −1 against it).
 */
data class RulingSide(override val curve: Circle, override val from: Double, override val to: Double, val slope: Double, val sign: Double) :
    PatchSide {
    override fun across(t: Double): Pair<Vec3, Vec3> {
        val frame = curve.frame
        val radial = frame.x * cos(t) + frame.y * sin(t)
        val turning = frame.y * cos(t) - frame.x * sin(t)
        val scale = sign / sqrt(1.0 + slope * slope)
        return (frame.z + radial * slope) * scale to turning * (slope * scale)
    }

    override fun bending(t: Double): Vec3 = (curve.point(t) - curve.frame.origin) * -1.0

    // A reflection turns the circle's axis round: the slope along it and the end it leaves towards change sign.
    override fun transformed(transform: Transform) = if (transform.reflects) {
        RulingSide(curve.transformed(transform), from, to, -slope, -sign)
    } else {
        RulingSide(curve.transformed(transform), from, to, slope, sign)
    }

    override fun reversed() = copy(from = to, to = from)
}

/** A curve in a plane of unit normal [normal]: the patch leaves square to it within the plane, to the side [sign] gives. */
data class PlaneSide(override val curve: Curve, override val from: Double, override val to: Double, val normal: Vec3, val sign: Double) :
    PatchSide {
    override fun across(t: Double): Pair<Vec3, Vec3> {
        val raw = normal cross curve.derivative(t)
        val rawRate = normal cross bending(t)
        val length = raw.length
        val unit = raw / length
        return unit * sign to (rawRate - unit * (unit dot rawRate)) * (sign / length)
    }

    override fun bending(t: Double): Vec3 = when (val shape = curve) {
        is Parabola -> shape.bend
        is Line -> Vec3.ZERO
        is Circle -> (shape.point(t) - shape.frame.origin) * -1.0
        else -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a set-back corner along a ${shape::class.simpleName} is not built yet")
    }

    // A reflection turns the cross product round, so the side is the other.
    override fun transformed(transform: Transform) =
        PlaneSide(curve.transformed(transform), from, to, transform.direction(normal), if (transform.reflects) -sign else sign)

    override fun reversed() = copy(from = to, to = from)
}

/**
 * A corner patch of as many sides as [sides], the set-back corner where blends of different sizes meet: defined exactly
 * by its sides and the directions it leaves them in, evaluated on demand, with no fitting. Its parameters lie in the
 * regular polygon of as many sides, its corners on the unit circle, side i from corner i to corner i + 1. Each side gives
 * a ribbon, its curve run out along its direction by [scale] per unit of distance from that side; the patch is the
 * ribbons blended with weights 1/dᵢ², dᵢ the distance from side i (Kato's transfinite interpolation), so along each side
 * it is that side's ribbon to first order: it passes through the curve and leaves it in the given direction, and meets
 * the surface beyond without a crease. Its derivatives are taken exactly, by the product and quotient rules.
 */
data class SetbackPatch(val sides: List<PatchSide>, val scale: Double) : Surface {
    init {
        if (sides.size < MIN_SIDES) fail(FailureKind.INVALID_INPUT, "a corner patch needs at least three sides")
    }

    private val count = sides.size
    private val apothem = cos(PI / count)
    private val corners = List(count) { k -> (2.0 * PI * k / count).let { Vec2(cos(it), sin(it)) } }

    /** Each side's unit normal pointing into the polygon: the distance from side i is the apothem plus its dot with a point. */
    private val inward = List(count) { i -> (corners[i] + corners[(i + 1) % count]).let { it * (-1.0 / it.length) } }

    override val periodU: Double? get() = null

    private class Value(val point: Vec3, val du: Vec3, val dv: Vec3)

    /** The distance of [uv] from side [i]: zero on it, positive inside. */
    private fun distance(i: Int, uv: Vec2): Double = apothem + (inward[i] dot uv)

    /** Side [i]'s ribbon where the distances from the sides are [d], with its derivatives. */
    private fun ribbon(i: Int, d: DoubleArray): Value {
        val side = sides[i]
        val (before, after) = (i + count - 1) % count to (i + 1) % count
        val sum = d[before] + d[after]
        val share = d[before] / sum
        val shareRate = (inward[before] * sum - (inward[before] + inward[after]) * d[before]) * (1.0 / (sum * sum))
        val span = side.to - side.from
        val t = side.from + span * share
        val tRate = shareRate * span
        val (direction, turning) = side.across(t)
        val reach = scale * d[i]
        val along = side.curve.derivative(t) + turning * reach
        val out = direction * scale
        return Value(
            side.curve.point(t) + direction * reach,
            along * tRate.x + out * inward[i].x,
            along * tRate.y + out * inward[i].y,
        )
    }

    private fun evaluate(uv: Vec2): Value {
        val d = DoubleArray(count) { distance(it, uv) }
        // Each side's weight is the product of the others' distances squared: plain loops, this runs for every point meshed.
        val weights = DoubleArray(count) { i -> product(d, i, i) }
        val total = weights.sum()
        val near = corners.withIndex().minBy { it.value.distanceTo(uv) }
        if (total <= CORNER_WEIGHT || uv.distanceTo(near.value) <= CORNER_REACH) return cornerValue(near.index, uv)
        val gradients = List(count) { i ->
            var sum = Vec2(0.0, 0.0)
            for (j in 0 until count) if (j != i) sum += inward[j] * (2.0 * d[j] * product(d, i, j))
            sum
        }
        val totalGradient = gradients.fold(Vec2(0.0, 0.0)) { sum, gradient -> sum + gradient }
        return (0 until count).fold(Value(Vec3.ZERO, Vec3.ZERO, Vec3.ZERO)) { sum, i ->
            val blend = weights[i] / total
            val blendRate = (gradients[i] - totalGradient * blend) * (1.0 / total)
            val r = ribbon(i, d)
            Value(
                sum.point + r.point * blend,
                sum.du + r.point * blendRate.x + r.du * blend,
                sum.dv + r.point * blendRate.y + r.dv * blend,
            )
        }
    }

    /** The product of the squares of [d] but for those at [skip] and [other]. */
    private fun product(d: DoubleArray, skip: Int, other: Int): Double {
        var product = 1.0
        for (k in d.indices) if (k != skip && k != other) product *= d[k] * d[k]
        return product
    }

    /**
     * At corner [k] every weight vanishes: the point is the two sides' shared end, and the derivatives are taken just
     * inside, where the patch is smooth and its tangent plane the one both sides' surfaces share at the corner.
     */
    private fun cornerValue(k: Int, uv: Vec2): Value {
        val value = evaluate(uv * (1.0 - CORNER_STEP))
        val side = sides[k]
        return Value(side.curve.point(side.from), value.du, value.dv)
    }

    override fun point(uv: Vec2): Vec3 = evaluate(uv).point

    override fun derivatives(uv: Vec2): Pair<Vec3, Vec3> = evaluate(uv).let { it.du to it.dv }

    override fun normal(uv: Vec2): Vec3 = derivatives(uv).let { (du, dv) -> (du cross dv).normalized() }

    /** The point on side [i] at [t] in the polygon. */
    private fun onSide(i: Int, t: Double): Vec2 {
        val side = sides[i]
        val share = (t - side.from) / (side.to - side.from)
        return corners[i] + (corners[(i + 1) % count] - corners[i]) * share
    }

    /** A point on one of the sides maps to that side of the polygon exactly; any other by Gauss–Newton from the nearest of a spread of points. */
    override fun parameters(p: Vec3): Vec2 {
        for ((i, side) in sides.withIndex()) {
            val t = side.curve.parameter(p)
            val within = (t - side.from) * (t - side.to) <= 0.0
            if (within && side.curve.point(t).distanceTo(p) <= ON_SIDE * scale) return onSide(i, t)
        }
        val start = seeds.minBy { it.second.distanceTo(p) }.first
        return (0 until NEAREST_STEPS).fold(start) { uv, _ ->
            val value = evaluate(uv)
            val miss = p - value.point
            val (a, b, c) = Triple(value.du dot value.du, value.du dot value.dv, value.dv dot value.dv)
            val (r, s) = (miss dot value.du) to (miss dot value.dv)
            val determinant = a * c - b * b
            if (determinant <= 0.0) uv else Vec2(uv.x + (c * r - b * s) / determinant, uv.y + (a * s - b * r) / determinant)
        }
    }

    /** Points spread over the polygon, rings of its own shape, from which the nearest point is refined. */
    private val seeds: List<Pair<Vec2, Vec3>> by lazy {
        spread.map { it to point(it) }
    }

    private val spread: List<Vec2> by lazy {
        RINGS.flatMap { ring ->
            (0 until count).flatMap { i ->
                SPREAD.map { share ->
                    (
                        corners[i] +
                            (corners[(i + 1) % count] - corners[i]) * share
                        ) *
                        ring
                }
            }
        } +
            Vec2(0.0, 0.0)
    }

    override fun signedDistance(p: Vec3): Double = parameters(p).let { (p - point(it)) dot normal(it) }

    override fun uRate(uv: Vec2, tangent: Vec3): Double {
        val (du, dv) = derivatives(uv)
        val normal = du cross dv
        return ((tangent cross dv) dot normal) / (normal dot normal)
    }

    override fun scan(level: Double): Scan =
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "a path across a set-back corner is not built yet; it is located by its parameters")

    override fun scanLevel(uv: Vec2): Double = uv.x

    /**
     * Moved by [transform]. A reflection would turn the normal, the derivatives crossed, round; the sides taken in the
     * other order, each from its other end, are the polygon reflected across its u axis, which runs v the other way and
     * keeps the normal on its side.
     */
    override fun transformed(transform: Transform) = if (transform.reflects) {
        SetbackPatch(sides.reversed().map { it.transformed(transform).reversed() }, scale)
    } else {
        SetbackPatch(sides.map { it.transformed(transform) }, scale)
    }

    override fun coincidesWith(other: Surface, tolerance: Tolerance, at: Vec3): Boolean = other == this

    /** Whether [uv] lies inside the polygon, the whole patch's face. */
    internal fun inside(uv: Vec2): Boolean = (0 until count).all { distance(it, uv) > 0.0 }

    /** Points well inside the patch: its middle, and halfway from it to each corner and each side's middle. */
    internal fun interior(): List<Vec3> = (
        listOf(Vec2(0.0, 0.0)) + corners.indices.flatMap { i ->
            listOf(corners[i] * HALF, (corners[i] + corners[(i + 1) % count]) * (HALF * HALF))
        }
        ).map(::point)

    /**
     * A box holding the whole patch: each point is a blend, with weights adding to one, of the ribbons' points, each its
     * side's curve run out by at most [scale] times the polygon's width, so the patch lies within the sides' boxes
     * grown by that much.
     */
    internal val box: Aabb by lazy {
        val grow = scale * 2.0 * apothem
        val points = sides.flatMap { side ->
            val axes = listOf(Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0))
            val inner = axes.flatMap { side.curve.extremes(it) }.filter { (it - side.from) * (it - side.to) < 0.0 }
            (listOf(side.from, side.to) + inner).map(side.curve::point)
        }
        val low = Vec3(points.minOf { it.x }, points.minOf { it.y }, points.minOf { it.z }) - Vec3(grow, grow, grow)
        val high = Vec3(points.maxOf { it.x }, points.maxOf { it.y }, points.maxOf { it.z }) + Vec3(grow, grow, grow)
        Aabb(low, high)
    }

    private companion object {
        const val NEAREST_STEPS = 24
        const val ON_SIDE = 1e-12
        const val CORNER_WEIGHT = 1e-300
        const val CORNER_REACH = 1e-12
        const val CORNER_STEP = 1e-9
        const val HALF = 0.5
        const val MIN_SIDES = 3
        val RINGS = listOf(0.15, 0.35, 0.55, 0.75, 0.9, 1.0)
        val SPREAD = listOf(0.0, 0.25, 0.5, 0.75)
    }
}

/** A set-back corner's bending is not bounded yet, so nothing is proven to cross it. */
internal fun SetbackPatch.notCrossable(): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "intersections with and blends across set-back corners are not built yet",
    listOf(sides.first().curve.point(sides.first().from)),
)
