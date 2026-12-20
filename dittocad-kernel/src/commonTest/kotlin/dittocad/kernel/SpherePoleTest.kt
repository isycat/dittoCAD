package dittocad.kernel

import dittocad.kernel.check.MeasureWork
import dittocad.kernel.check.area
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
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

class SpherePoleTest {
    private val radius = 1.5
    private val name = FaceName("cap")

    private fun cap(at: Vec3, cut: Double): Body {
        val foot = at + Vec3.X * cut
        val circle = Circle(Frame(foot, Vec3.Y, Vec3.Z), sqrt(radius * radius - cut * cut))
        val start = PI / 8.0
        val pin = Vertex(circle.point(start))
        val rim = Edge(circle, start, start + 2.0 * PI, pin, pin)
        val shape = Sphere(Frame(at, Vec3.X, Vec3.Y), radius)
        val curved = Face(shape, true, listOf(Loop(listOf(Coedge(rim, true)))), name)
        val flat = Face(Plane(Frame(foot, Vec3.Z, Vec3.Y)), true, listOf(Loop(listOf(Coedge(rim, false)))), FaceName("disk"))
        return Body(listOf(curved, flat))
    }

    private fun measured(at: Vec3, cut: Double) {
        val part = cap(at, cut)
        val height = radius - cut
        val result = checkedProperties(part)
        assertNear(2.0 * PI * radius * height, checkNotNull(part.faceCalled(name)).area())
        assertNear(PI * height * height * (2.0 * radius + cut) / 3.0, result.volume)
        val centre = 3.0 * (radius + cut) * (radius + cut) / (4.0 * (2.0 * radius + cut))
        assertNear(0.0, (at + Vec3.X * centre).distanceTo(result.centroid))
    }

    @Test
    fun aCircleNearBothPolesMeasuresTheSameCapAfterTranslation() {
        for (cut in listOf(0.03, 0.0003)) {
            measured(Vec3.ZERO, cut)
            measured(Vec3(-7.0, 3.0, 2.0), cut)
        }
    }

    @Test
    fun aCapAddsNoWorkForDistantSolids() {
        fun points(count: Int): Long {
            val others = (1..count).flatMap {
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$it", Frame.WORLD.copy(origin = Vec3.X * (10.0 * it))).orThrow().faces
            }
            val model = Body(cap(Vec3.Y * count.toDouble(), 0.03).faces + others)
            val before = MeasureWork.points
            val area = checkNotNull(model.faceCalled(name)).area()
            assertNear(2.0 * PI * radius * (radius - 0.03), area)
            return MeasureWork.points - before
        }
        val count = points(10)
        assertTrue(count > 0)
        assertEquals(count, points(1000))
    }
}
