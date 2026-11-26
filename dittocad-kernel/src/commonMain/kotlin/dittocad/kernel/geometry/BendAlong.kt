package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3

/**
 * How the surface bends along a direction that turns by at most m from the nearest of [directions], within [reach] of
 * [p]: its normal curvature along it at most `fixed + perRadius (off + m)²`, and its normal turning along it at most
 * `fixed + perRadius (off + m)`. A plane bends along none; a cylinder only by the direction's share off its axis, at
 * most [BendAlong.off] plus the turn, over its radius, wherever on it; any other surface by its bend there whatever the
 * direction.
 */
internal fun Surface.bendAlong(directions: List<Vec3>, p: Vec3, reach: Double): BendAlong = when (this) {
    is Plane -> BendAlong(0.0, 0.0, 0.0)
    is Cylinder -> BendAlong(directions.maxOf { (it cross frame.z).length }, 1.0 / radius, 0.0)
    else -> BendAlong(0.0, 0.0, curvatureBound(p, reach))
}

/** How a surface bends along a direction, as [bendAlong] gives it. */
internal class BendAlong(val off: Double, val perRadius: Double, val fixed: Double)
