package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3

/**
 * The least the surface's derivatives cross to where they are more than rounding leaves of them: a share of what a net
 * of this size crosses to over its parameters' span.
 */
internal fun BSplineSurface.crossFloor(): Double {
    val size = hull.size.length
    return CLOSED * (size / (spanU.endInclusive - spanU.start)) * (size / (spanV.endInclusive - spanV.start))
}

/**
 * The least [this] surface's derivatives cross to where they are more than rounding leaves of them: a B-spline's, or that
 * of the B-spline an offset is taken from; nothing for a surface in closed form, whose derivatives cross exactly.
 */
internal val Surface.crossRounding: Double
    get() = when (this) {
        is BSplineSurface -> crossFloor
        is OffsetSurface -> crossFloor
        else -> 0.0
    }

/**
 * The normal the surface comes to at [uv], where its derivatives cross to less than [floor], from towards the middle of
 * its parameters: what the derivatives turn to crossing there, by their own rates. Where two rows of the net are one
 * point each those rates are nothing at the side too, and they are read a step inside, then a longer one: far enough in
 * that they are more than rounding leaves of them. [curved] gives the surface's derivatives and their rates.
 */
internal fun BSplineSurface.closingNormal(uv: Vec2, floor: Double, curved: (Vec2) -> BSplineSurface.Curved): Vec3 {
    val inX = (spanU.start + spanU.endInclusive) / 2 - uv.x
    val inY = (spanV.start + spanV.endInclusive) / 2 - uv.y
    for (i in INSIDE_STEPS.indices) {
        val step = INSIDE_STEPS[i]
        val at = curved(Vec2(uv.x + inX * step, uv.y + inY * step))
        val cross = at.du cross at.dv
        if (cross.length > floor) return cross.normalized()
        val turning = (at.du cross (at.duv * inX + at.dvv * inY)) + ((at.duu * inX + at.duv * inY) cross at.dv)
        if (turning.length > floor) return turning.normalized()
    }
    fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a B-spline surface has no normal where it closes to a point from every side",
        listOf(point(uv)),
    )
}

/** How far towards the middle of its parameters, in shares of the way, a normal is read where the derivatives cross to nothing. */
private val INSIDE_STEPS = doubleArrayOf(0.0, 1e-6, 1e-3)

/** The share of what a net of its size crosses to under which derivatives crossed are rounding alone. */
private const val CLOSED = 1e-9
