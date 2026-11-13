package dittocad.drawing

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import kotlin.math.abs

/**
 * Where [face] turns away from a reader looking along -[toward]: the points of its surface whose normal is square to the
 * line of sight. A point near the outline is carried onto it by Newton's method over the surface's parameters, so the
 * outline drawn lies on the surface, whatever the surface, not on its mesh.
 */
internal class Outline(private val face: Face, private val toward: Vec3) {
    /** How many points could not be carried onto the outline and were kept where the mesh had them. */
    var unsettled = 0
        private set

    /** [near], a point near the outline, carried onto it; [near] itself where the method does not settle. */
    fun onto(near: Vec3): Vec3 {
        val surface = face.surface
        val start = surface.parameters(near)
        tailrec fun settle(uv: Vec2, left: Int): Vec2? {
            val facing = facing(uv)
            if (abs(facing) <= SETTLED) return uv
            val next = if (left == 0) null else stepped(uv, facing)
            return if (next == null) null else settle(next, left - 1)
        }
        val settled = settle(start, MOST_STEPS)?.let(surface::point)?.takeIf {
            it.distanceTo(near) <=
                FARTHEST + near.distanceTo(surface.point(start))
        }
        if (settled == null) unsettled++
        return settled ?: near
    }

    /** One step of Newton's method from [uv], where the facing is [facing]; null where the facing does not change. */
    private fun stepped(uv: Vec2, facing: Double): Vec2? {
        val slope = Vec2(
            (facing(uv + Vec2(STEP, 0.0)) - facing(uv - Vec2(STEP, 0.0))) / (2 * STEP),
            (facing(uv + Vec2(0.0, STEP)) - facing(uv - Vec2(0.0, STEP))) / (2 * STEP),
        )
        val steep = slope dot slope
        return if (steep == 0.0) null else uv - slope * (facing / steep)
    }

    private fun facing(uv: Vec2): Double = face.surface.normal(uv) dot toward

    private companion object {
        /** How square to the line of sight the normal is, as a cosine, for a point to be on the outline. */
        const val SETTLED = 1e-13

        /** The step in each parameter the slope of the facing is measured over. */
        const val STEP = 1e-7

        const val MOST_STEPS = 32

        /** The farthest, in millimetres, the outline may lie from the mesh's point for it to be the same outline. */
        const val FARTHEST = 1.0
    }
}
