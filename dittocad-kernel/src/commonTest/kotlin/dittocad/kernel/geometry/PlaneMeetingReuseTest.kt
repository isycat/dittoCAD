package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PlaneMeetingReuseTest {
    private val fit = Tolerance.DEFAULT
    private val side = Plane(Frame.fromZ(Vec3.X * 2.0, Vec3.X))
    private val cone = Cone(Frame.WORLD, 2.0, 0.5)
    private val box = Aabb(Vec3(1.0, -1.0, -1.0), Vec3(3.0, 1.0, 1.0))

    @Test
    fun unrelatedClippingPlanesDoNotDisplaceTheWallTrace() {
        for (count in listOf(10, 1000)) {
            forgetLately()
            val first = assertIs<SurfaceIntersection.Curves>(intersect(side, cone, fit, box))
            val curve = assertIs<IntersectionCurve>(first.curves.single())
            val p = Vec3.X * 2.0
            assertTrue(curve.point(curve.parameter(p)).distanceTo(p) <= fit.linear)
            for (i in 1..count) {
                val low = Plane(Frame.fromZ(Vec3.Y * i.toDouble(), Vec3.Y))
                val high = Plane(Frame.fromZ(Vec3.Z * i.toDouble(), Vec3.Z))
                intersect(low, side, fit, box)
                intersect(high, side, fit, box)
            }
            val cells = TracingWork.cells
            val meetings = TracingWork.meetings
            assertEquals(first, intersect(side, cone, fit, box))
            assertEquals(cells, TracingWork.cells)
            assertEquals(meetings, TracingWork.meetings)
            forgetLately()
            assertEquals(0L, knotsKeptLately())
        }
    }
}
