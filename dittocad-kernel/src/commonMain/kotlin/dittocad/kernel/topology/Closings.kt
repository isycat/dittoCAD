package dittocad.kernel.topology

import dittocad.kernel.geometry.Closing
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2

/**
 * Whether the face holds the point its surface closes to at [closing], a cone's apex or a sphere's pole: whether it
 * holds the surface beside it, a little way off it round the axis. The point itself has no u of its own, and is
 * found on no face: a drill point's cone, whole, was boxed from its rim alone, and a ray from under the point passed
 * through it uncounted, so a block drilled blind was found to hold nothing below its hole (report 405).
 */
internal fun Face.holds(closing: Closing, rim: Aabb = bounds): Boolean {
    val step = (if (surface is Cone) rim.size.length else 1.0) * CLOSING_STEP * (if (closing.highest == true) -1.0 else 1.0)
    return (0 until CLOSING_SIDES).any { k ->
        locate(surface.point(Vec2(TWO_PI * k / CLOSING_SIDES, closing.level + step)), Tolerance.DEFAULT) == Containment.INSIDE
    }
}

/** How far off a point a surface closes to, as a share of its face's size or in radians, the surface is looked at beside it. */
private const val CLOSING_STEP = 1e-4

/** How many places round the axis the surface is looked at beside such a point. */
private const val CLOSING_SIDES = 4
