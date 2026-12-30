package dittocad.kernel

import dittocad.kernel.check.MeasureWork
import dittocad.kernel.check.areaMoments
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConeTrimMeasureWorkTest {
    private val cone = Cone(Frame.WORLD, 4.0, 0.5)

    private fun radius(z: Double) = cone.radius + cone.slope * z

    private fun ring(z: Double, count: Int): Loop {
        val circle = Circle(Frame(Vec3.Z * z, Vec3.X, Vec3.Y), radius(z))
        fun angle(i: Int) = 2 * PI * i / count
        val pins = List(count) { Vertex(circle.point(angle(it))) }
        val uses = List(count) { i ->
            Coedge(Edge(circle, angle(i), angle(i + 1), pins[i], pins[(i + 1) % count]), true)
        }
        return Loop(uses)
    }

    private fun measure(low: Double, high: Double, loops: List<Loop>) {
        val (area, moment) = Face(cone, true, loops, FaceName("band")).areaMoments()
        val sum = radius(low) + radius(high)
        val height = high - low
        val centre = low + height * (radius(low) + 2 * radius(high)) / (3 * sum)
        assertNear(PI * sum * height * sqrt(1 + cone.slope * cone.slope), area)
        assertNear(Vec3.Z * centre, moment / area)
    }

    private fun work(count: Int): Long {
        val top = ring(1.0, count).reversed()
        measure(-1.0, 1.0, listOf(top, ring(-1.0, 1)))
        forgetLately()
        val before = MeasureWork.points
        measure(-2.0, 1.0, listOf(ring(-2.0, 1), top))
        return MeasureWork.points - before
    }

    @Test
    fun trimmingOneRimAndChangingLoopOrderOnlyIntegratesTheNewRim() {
        val small = work(10)
        assertTrue(small > 0)
        assertEquals(small, work(1_000))
    }

    @Test
    fun droppingTheLowerRimMeasuresFromTheApex() {
        val top = ring(1.0, 10).reversed()
        measure(-1.0, 1.0, listOf(top, ring(-1.0, 1)))
        measure(-cone.radius / cone.slope, 1.0, listOf(top))
    }
}
