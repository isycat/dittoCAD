package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.hasOverlapping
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
    is BSplineSurface -> pieceTree.hasOverlapping(box, margin)
    is OffsetSurface -> base.pieceTree.hasOverlapping(box, margin + abs(distance))
    else -> true
}

/** The stretch of [curve] from [from] to [to], read at [samples] + 1 evenly spread points: the same curve, not an equal one. */
internal class CurveStretch(val curve: Curve, val from: Double, val to: Double, val samples: Int) {
    /** The [k]-th of its points. */
    fun point(k: Int): Vec3 = curve.point(parameter(k))

    /** The parameter of the [k]-th of its points. */
    fun parameter(k: Int): Double = from + (to - from) * k / samples
}

internal class StretchLevels(stretch: CurveStretch) {
    private val curve = Weak(stretch.curve)
    private val from = stretch.from
    private val to = stretch.to
    private val levels = DoubleArray(stretch.samples + 1) { Double.NaN }

    val sampleCount: Int get() = levels.size

    fun matches(stretch: CurveStretch): Boolean = curve.get() === stretch.curve &&
        from == stretch.from && to == stretch.to && sampleCount == stretch.samples + 1

    inline fun at(k: Int, read: () -> Double): Double = levels[k].takeUnless(Double::isNaN) ?: read().also { levels[k] = it }
}

// An offset reads its base's signed distances and subtracts its own distance.
internal fun Surface.levelsAlong(along: CurveStretch): (Int) -> Double {
    val (read, less) = when (this) {
        is OffsetSurface -> base to distance
        else -> this to 0.0
    }
    val kept = (read as? BSplineSurface)?.shapeRead?.let { shape ->
        shape.along?.takeIf { it.matches(along) } ?: StretchLevels(along).also { shape.along = it }
    }
    return if (kept == null) {
        { k -> read.signedDistance(along.point(k)) - less }
    } else {
        { k -> kept.at(k) { read.signedDistance(along.point(k)) } - less }
    }
}
