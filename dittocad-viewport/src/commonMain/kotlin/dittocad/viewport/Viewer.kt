package dittocad.viewport

import dittocad.kernel.math.Vec3

/**
 * Where a view is seen from: an eye at a point, or for a parallel view a viewer infinitely far off along a direction.
 * Both are one point in homogeneous coordinates, [at] with [weight] 1 for an eye and 0 for a viewer afar, so a side of a
 * plane and the way to the viewer are worked out the same for both.
 */
class Viewer private constructor(private val at: Vec3, private val weight: Double) {
    /** Which side of [plane] the viewer is on: positive in front. Only its sign means anything for a viewer afar. */
    internal fun over(plane: PlaneOf): Double = (plane.normal dot at) - plane.offset * weight

    /** The way from [point] towards the viewer, of no particular length. */
    internal fun from(point: Vec3): Vec3 = at - point * weight

    companion object {
        /** An eye at [eye]. */
        fun at(eye: Vec3) = Viewer(eye, 1.0)

        /** A viewer infinitely far off along [direction], as a parallel view is seen from. */
        fun afar(direction: Vec3) = Viewer(direction, 0.0)
    }
}
