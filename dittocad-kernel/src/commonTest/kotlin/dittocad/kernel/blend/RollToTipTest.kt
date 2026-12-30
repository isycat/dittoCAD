package dittocad.kernel.blend

import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.PipeSectionWork
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Trace
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RollToTipTest {
    private val fit = Tolerance(linear = 0.001)
    private val wall = Plane(Frame.fromZ(Vec3.ZERO, Vec3.Y))
    private val arc = Sphere(Frame.fromZ(Vec3.Z * 5.0, Vec3.Y), 5.0)

    // The floor meets the rim one file tolerance along from the bottom of the arc, within the tip's angular allowance.
    private val tip = asin(fit.linear / arc.radius)
    private val height = 1.0 + rim(tip).z
    private val offset = Plane(Frame.fromZ(Vec3.Z * height, Vec3.Z))
    private val split = acos(1.0 - height / arc.radius)
    private val mid = (tip + split) / 2
    private val ends = (rim(split) + Vec3.Y) to (rim(tip) + Vec3.Z)
    private val region = Aabb(rim(tip), rim(split)).grown(1.0)

    private fun rim(t: Double) = Vec3(5 * sin(t), 0.0, 5 * (1 - cos(t)))

    private fun pipe(extra: Int): Pipe {
        val angles = (-8..16).map { split * it / 8 } + (1..extra).map { split * (2.0 + it.toDouble() / extra) }
        val trace = Trace(
            angles.map(::rim),
            angles.map { Vec3(cos(it), 0.0, sin(it)) },
            false,
            List(angles.lastIndex) { 1.0 / arc.radius },
        )
        return Pipe(IntersectionCurve(arc, wall, trace), 1.0, wall, -PI)
    }

    private fun ball(t: Double): Vec3 {
        val q = rim(t)
        val across = (height - q.z) / cos(t)
        return Vec3(q.x - across * sin(t), sqrt(1 - across * across), height)
    }

    @Test
    fun onlyTheNearbyPiecesChooseTheBranchThroughTheBall() {
        val reads = listOf(10, 1000).map { count ->
            val pipe = pipe(count)
            val middle = RimBall(pipe.spine.parameter(rim(mid)), ball(mid))
            val before = PipeSectionWork.pieces
            val cells = TracingWork.cells
            val curve = assertNotNull(pipe.rollToTip(offset, region, middle, ends, fit))
            assertEquals(0L, TracingWork.cells - cells)
            for (p in listOf(ends.first, ball(mid), ends.second)) {
                assertTrue(curve.point(curve.parameter(p)).distanceTo(p) <= fit.linear)
            }
            PipeSectionWork.pieces - before
        }
        assertTrue(reads.first() > 0)
        assertEquals(reads.first(), reads.last())
    }

    @Test
    fun twoIndistinguishableBallsAndACurvedFloorNeedTheFullMeeting() {
        val pipe = pipe(10)
        val close = asin(sqrt(2.0) * fit.linear / arc.radius)
        val at = ball(close)
        assertTrue(at.y > 0.0 && 2 * at.y < fit.linear)
        assertNull(pipe.rollToTip(offset, region, RimBall(pipe.spine.parameter(rim(close)), at), ends, fit))
        val centre = ball(mid)
        val curved = Sphere(Frame.fromZ(centre - Vec3.Z, Vec3.Z), 1.0)
        assertNull(pipe.rollToTip(curved, region, RimBall(pipe.spine.parameter(rim(mid)), centre), ends, fit))
    }
}
