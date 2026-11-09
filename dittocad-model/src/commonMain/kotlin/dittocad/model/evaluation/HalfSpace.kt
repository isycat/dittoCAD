package dittocad.model.evaluation

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.max

/** What a cut by a plane takes away: the side of the plane its normal points to, as far as the bodies there reach. */
internal object HalfSpace {
    /**
     * A box standing on the plane through [origin] square to [away], on the side [away] points to: reaching past every
     * one of [bodies] there and wider than all of them by [PAST] each way, its faces named after [name]. Its face on the
     * plane lies on it exactly; where no body reaches past the plane, it is [PAST] deep and meets none.
     */
    fun beyond(origin: Vec3, away: Vec3, bodies: Collection<Body>, name: String, tolerance: Tolerance): Outcome<Body> {
        val frame = Frame.fromZ(origin, away)
        val corners = bodies.map { it.bounds }.reduceOrNull(Aabb::union)?.let(::cornersOf).orEmpty().map(frame::toLocal)
        val (left, right) = (corners.minOfOrNull { it.x } ?: 0.0) - PAST to (corners.maxOfOrNull { it.x } ?: 0.0) + PAST
        val (near, far) = (corners.minOfOrNull { it.y } ?: 0.0) - PAST to (corners.maxOfOrNull { it.y } ?: 0.0) + PAST
        val depth = max(corners.maxOfOrNull { it.z } ?: 0.0, 0.0) + PAST
        return Solids.extrude(Profile.rectangle(right - left, far - near, corner = Vec2(left, near)), frame, depth, name, tolerance)
    }

    private fun cornersOf(box: Aabb): List<Vec3> = listOf(box.min.x, box.max.x).flatMap { x ->
        listOf(box.min.y, box.max.y).flatMap { y -> listOf(box.min.z, box.max.z).map { z -> Vec3(x, y, z) } }
    }

    /** How far, in millimetres, the box reaches past the bodies each way. */
    private const val PAST = 1.0
}
