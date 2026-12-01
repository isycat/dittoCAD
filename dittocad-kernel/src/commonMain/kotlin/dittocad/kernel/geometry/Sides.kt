package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs

/**
 * A value nought where [p] is on the surface and of its signed distance's sign about it: the signed distance itself,
 * but for an offset its base's less the offset's distance, which is the offset's along the base's normal through [p]'s
 * foot. Where the offset is regular the two are nought and of one sign together, and the base is searched once where
 * the offset's own nearest point is searched from the base's and from its spread both.
 */
internal fun Surface.level(p: Vec3): Double = when (this) {
    is OffsetSurface -> base.signedDistance(p) - distance
    else -> signedDistance(p)
}

/**
 * Whether the surface may come within [margin] of [box]: false only where no piece of it does, each in its box, an
 * offset's base's grown by its distance. Always true for a surface told in closed form.
 */
internal fun Surface.mayMeet(box: Aabb, margin: Double): Boolean = when (this) {
    is BSplineSurface -> pieceTree.overlapping(box, margin).isNotEmpty()
    is OffsetSurface -> base.pieceTree.overlapping(box, margin + abs(distance)).isNotEmpty()
    else -> true
}

/** The stretch of [curve] from [from] to [to], read at [samples] + 1 evenly spread points: the same curve, not an equal one. */
internal class CurveStretch(val curve: Curve, val from: Double, val to: Double, val samples: Int) {
    /** The [k]-th of its points. */
    fun point(k: Int): Vec3 = curve.point(parameter(k))

    /** The parameter of the [k]-th of its points. */
    fun parameter(k: Int): Double = from + (to - from) * k / samples

    override fun equals(other: Any?): Boolean = other is CurveStretch && other.curve === curve && sameStretch(other)

    private fun sameStretch(other: CurveStretch) = other.from == from && other.to == to && other.samples == samples

    // Of the stretch alone: a curve's own hash reads all of it, and stretches of two curves alike are told apart by [equals].
    override fun hashCode(): Int = from.hashCode() xor to.hashCode() xor samples
}

/**
 * The surface's [level] at each point of [along], by its index: a B-spline's signed distances, and an offset's base's,
 * are each read once and kept with the surface ([ShapeRead.along]), so an offset of it by any distance reads none again.
 */
internal fun Surface.levelsAlong(along: CurveStretch): (Int) -> Double {
    val (read, less) = when (this) {
        is OffsetSurface -> base to distance
        else -> this to 0.0
    }
    val kept = (read as? BSplineSurface)?.shapeRead?.let { shape ->
        shape.along?.get(along)
            ?: DoubleArray(along.samples + 1) { Double.NaN }.also { shape.along = shape.along.orEmpty() + (along to it) }
    }
    return { k ->
        val held = kept?.get(k)?.takeUnless(Double::isNaN)
        (held ?: read.signedDistance(along.point(k)).also { kept?.set(k, it) }) - less
    }
}
