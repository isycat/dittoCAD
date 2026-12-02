package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The box of a closed traced edge that is all but level: a cylinder a hundredth of a micron off a torus's axis meets
 * it along a ring whose height changes by seven nanometres all round. Its tangent's share along the axis stays near
 * nothing while its bend allows it a twentieth of a radian a piece, so no piece proves itself free of a turn until it
 * is halved to the nanometre. Only stretches that may reach past the highest and lowest points already found are
 * searched: the box is the one the surfaces give, and 2.4 million points of the ring were found for it before.
 */
class NearlyLevelEdgeBoxTest {
    @Test
    fun aNearlyLevelRingsBoxSearchesOnlyWhereItMayReachFurther() {
        val torus = Torus(Frame.WORLD, MAJOR, MINOR)
        val cylinder = Cylinder(Frame(Vec3(OFF, 0.0, 0.0), Vec3.X, Vec3.Y), RADIUS)
        val met = assertIs<SurfaceIntersection.Curves>(intersect(torus, cylinder, Tolerance.DEFAULT, REGION))
        val ring = assertIs<IntersectionCurve>(met.curves.single())
        val turn = ring.period ?: error("the ring closes")
        val before = TracingWork.curvePoints
        val box = Edge(ring, 0.0, turn, Vertex(ring.point(0.0)), Vertex(ring.point(turn))).bounds
        val found = TracingWork.curvePoints - before
        // Round the cylinder, the torus's tube lies at RADIUS - MAJOR from its middle, give or take OFF.
        val low = sqrt(MINOR * MINOR - (RADIUS - MAJOR + OFF).let { it * it })
        val high = sqrt(MINOR * MINOR - (RADIUS - MAJOR - OFF).let { it * it })
        val exact = Aabb(Vec3(OFF - RADIUS, -RADIUS, low), Vec3(OFF + RADIUS, RADIUS, high))
        listOf(box.min - exact.min, box.max - exact.max).forEach { gap ->
            assertTrue(listOf(gap.x, gap.y, gap.z).all { abs(it) <= CLOSE }, "the box $box is the ring's, $exact")
        }
        assertTrue(found <= POINTS, "the box took $found of the ring's points")
    }

    private companion object {
        const val MAJOR = 10.0
        const val MINOR = 3.0
        const val RADIUS = 11.0
        const val OFF = 1e-5
        const val CLOSE = 1e-9
        val REGION = Aabb(Vec3(-20.0, -20.0, 0.0), Vec3(20.0, 20.0, 20.0))

        // 99 165 measured; 2 411 586 when every turn along each axis was sought.
        const val POINTS = 100_000L
    }
}
