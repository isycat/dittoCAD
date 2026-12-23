package dittocad.kernel

import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A pipe's ring is the circle square to its centre path, whatever its reference's gradient says at the centre: a
 * reference whose nearest point to the centre lies on another sheet than the one the path keeps its distance from gives
 * a gradient that leans along the path, and a ring drawn about that would lie off the tube its distances speak of. A
 * path round a ball where a level cuts it, with a slanted plane as the reference: every point of the tube is read back
 * where it is, its normal points out from the path, and its derivatives are those of its points.
 */
class PipeRingSquareTest {
    private val spine = assertNotNull(
        branchNear(Sphere(Frame.WORLD, BALL), Plane(Frame.WORLD), Vec3(BALL, 0.0, 0.0), Aabb(Vec3(-1.0, -1.0, -1.0), Vec3(1.0, 1.0, 1.0))),
    )
    private val slanted = Plane(Frame.fromZ(Vec3(0.0, 0.0, -1.0), Vec3(1.0, 0.0, 1.0)))
    private val pipe = Pipe(spine, RADIUS, slanted, -PI)
    private val centre = Vec3(0.0, BALL, 0.0)
    private val onTube = centre + Vec3(0.0, 0.6, 0.8) * RADIUS

    @Test
    fun aPointOfTheTubeIsReadBackWhereItIsWithItsNormalOutFromThePath() {
        val uv = pipe.parameters(onTube)
        assertTrue(pipe.point(uv).distanceTo(onTube) < CLOSE, "read back ${pipe.point(uv).distanceTo(onTube)} off")
        val out = (onTube - spine.point(uv.x)).normalized()
        assertTrue((pipe.normal(uv) - out).length < CLOSE, "the normal leans ${(pipe.normal(uv) - out).length} off the way out")
    }

    @Test
    fun itsDerivativesAreThoseOfItsPoints() {
        val uv = pipe.parameters(onTube)
        val (du, dv) = pipe.derivatives(uv)
        val alongU = (pipe.point(Vec2(uv.x + STEP, uv.y)) - pipe.point(Vec2(uv.x - STEP, uv.y))) / (2 * STEP)
        val alongV = (pipe.point(Vec2(uv.x, uv.y + STEP)) - pipe.point(Vec2(uv.x, uv.y - STEP))) / (2 * STEP)
        assertTrue((du - alongU).length < MEASURED, "along the path ${(du - alongU).length} off")
        assertTrue((dv - alongV).length < MEASURED, "round the ring ${(dv - alongV).length} off")
        assertTrue(((du cross dv).normalized() cross pipe.normal(uv)).length < MEASURED, "the normal is square to both")
    }

    private companion object {
        const val BALL = 0.3
        const val RADIUS = 0.1
        const val CLOSE = 1e-9
        const val STEP = 1e-5
        const val MEASURED = 1e-6
    }
}
