package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Section
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.InterruptedRim
import dittocad.kernel.construct.RimStrips
import dittocad.kernel.construct.RoundBorders
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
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
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class InterruptedRimTest {
    private val source = InterruptedWheel()
    private val edges = Blends.edgesBetween(source.body, source.bevel.name, source.side.name)
    private val size = 0.5
    private val fit = Tolerance.DEFAULT
    private val error = fit.linear * source.radius * source.radius

    @Test
    fun twoInterruptedEdgesShareOneTurningCircle() {
        assertTrue(BodyCheck.findings(source.body).isEmpty())
        val made = assertNotNull(InterruptedRim.trim(source.body, edges, Section.Flat(size), "cut", fit))
        val trims = made.faces.filter { it.surface is Cone && it.name.value.startsWith("cut") }
        assertEquals(2, trims.size)
        for (face in trims) {
            assertEquals(sqrt(2.0) - 1.0, assertIs<Cone>(face.surface).slope, fit.angular)
        }
        assertEquals(emptyList(), BodyCheck.findings(made))
        // Integrate axial height against the circumference remaining between two flats at y = ±4.9.
        assertEquals(-2.593428679, checkedProperties(made).volume - checkedProperties(source.body).volume, error)
    }

    @Test
    fun aClosedArcKeepsTheOriginalTubeAndCanOverhangTheRim() {
        val first = assertNotNull(InterruptedRim.trim(source.body, edges, Section.Round(size), "round", fit))
        assertEquals(emptyList(), BodyCheck.findings(first))
        val before = checkedProperties(source.body).volume
        assertEquals(-0.150492686, checkedProperties(first).volume - before, error)
        val strips = assertNotNull(RimStrips.of(source.body, source.bevel, fit))
        assertNull(strips.cut(Section.Round(size), "round", distance = size / sqrt(2.0)))
        val moved = assertNotNull(strips.cut(Section.Round(size), "round", distance = size))
        val roll = moved.faces.filter { it.surface is Torus }
        assertEquals(2, roll.size)
        for (face in roll) {
            val tube = assertIs<Torus>(face.surface)
            assertEquals(size, tube.minor, fit.linear)
            assertEquals(source.radius - size, tube.major, fit.linear)
            assertEquals(size * sqrt(2.0), tube.frame.origin.z, fit.linear)
        }
        val front = assertNotNull(moved.faceCalled(source.bevel.name))
        assertEquals(source.radius + size * (sqrt(2.0) - 1.0), assertIs<Cone>(front.surface).radius, fit.linear)
        assertEquals(emptyList(), BodyCheck.findings(moved))
        assertEquals(3.661479233, checkedProperties(moved).volume - before, error)
    }

    @Test
    fun rejectsAnIncompletePickAndAContactInsideTheSlot() {
        assertEquals(2, edges.size)
        assertNull(InterruptedRim.trim(source.body, edges.take(1), Section.Round(size), "cut", fit))
        assertNull(InterruptedRim.trim(source.body, edges, Section.Round(size / 2), "cut", fit))
        assertNull(InterruptedRim.trim(source.body, edges, Section.Flat(size, size / 2), "cut", fit))
        assertNull(InterruptedRim.closed(source.body, source.body, source.bevel, size, fit))
    }

    @Test
    fun followingTheProfileVisitsOnlyItsOwnTwoConicalFaces() {
        fun visits(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(2 * source.radius, 2.0 * it, 0.0), "box$it") }
            val group = Body(source.body.faces + others.flatMap { it.faces })
            val distant = others.last().faces.last()
            var visited = 0
            val rim = RimStrips.of(group, source.bevel, fit) { edge ->
                visited++
                assertTrue(edge in source.body.edges)
                group.facesOn(edge)
            }
            val made = assertNotNull(assertNotNull(rim).cut(Section.Flat(size), "cut"))
            assertSame(distant, made.faceCalled(distant.name))
            return visited
        }

        val expected = source.body.faces.filter { it.surface is Cone }.sumOf { it.edges.size }
        assertEquals(expected, visits(10))
        assertEquals(expected, visits(1000))
    }
}

private class InterruptedWheel {
    val radius = 5.0
    private val inner = 4.5
    private val height = 5.0
    private val sideHeight = 3.0
    private val turn = radius - inner
    private val inset = 4.9
    private val angle = asin(inset / radius)
    private val cone = Cone(Frame.WORLD, inner, 1.0)
    private val cylinder = Cylinder(Frame.WORLD, radius)
    private val borders = RoundBorders(Tolerance.DEFAULT)

    private fun circle(z: Double, r: Double = radius) = Circle(Frame.WORLD.copy(origin = Vec3.Z * z), r)

    private fun along(a: Vertex, b: Vertex): Coedge {
        val line = b.position - a.position
        return Coedge(Edge(Line(a.position, line.normalized()), 0.0, line.length, a, b), true)
    }

    private fun arc(c: Circle, a: Vertex, b: Vertex, start: Double, end: Double) = Coedge(Edge(c, start, end, a, b), true)

    private fun face(id: String, surface: Surface, forward: Boolean, vararg edges: Coedge) =
        Face(surface, forward, listOf(Loop(edges.toList())), FaceName(id))

    private inner class Seam(val phi: Double) {
        val heel = Vertex(circle(0.0, inner).point(phi))
        val lip = Vertex(circle(turn).point(phi))
        val back = Vertex(circle(height).point(phi))
        val across = along(heel, lip)
        val upright = along(lip, back)
    }

    private inner class Half(a: Seam, b: Seam, sign: Double, id: String) {
        val front = arc(circle(0.0, inner), a.heel, b.heel, a.phi, a.phi + PI)
        val rear = arc(circle(height), a.back, b.back, a.phi, a.phi + PI)
        private val from = a.phi + angle
        private val to = a.phi + PI - angle
        private val p = Vertex(circle(turn).point(from))
        private val q = Vertex(circle(turn).point(to))
        private val u = Vertex(circle(sideHeight).point(from))
        private val v = Vertex(circle(sideHeight).point(to))
        private val wall = Plane(Frame.fromZ(Vec3.Y * (sign * inset), Vec3.Y * sign))
        private val floor = Plane(Frame.WORLD.copy(origin = Vec3.Z * sideHeight))
        private val crossing = checkNotNull(borders.crossing(cone, wall, p, q))
        private val low = checkNotNull(borders.between(crossing, p, q))
        private val left = arc(circle(turn), a.lip, p, a.phi, from)
        private val right = arc(circle(turn), q, b.lip, to, a.phi + PI)
        private val high = arc(circle(sideHeight), u, v, from, to)
        private val up = along(p, u)
        private val last = along(q, v)
        private val top = along(u, v)
        val bevel = face("$id.bevel", cone, true, front, b.across, right.reversed(), low.reversed(), left.reversed(), a.across.reversed())
        val notch = face("$id.notch", wall, true, low, last, top.reversed(), up.reversed())
        val stop = face("$id.stop", floor, false, top, high.reversed())
        val rim = face(
            "$id.rim",
            cylinder,
            true,
            left,
            up,
            high,
            last.reversed(),
            right,
            b.upright,
            rear.reversed(),
            a.upright.reversed(),
        )
    }

    private val first = Seam(0.0)
    private val last = Seam(PI)
    private val upper = Half(first, last, 1.0, "upper")
    private val lower = Half(last, first, -1.0, "lower")
    private val front = face("front", Plane(Frame.WORLD), false, lower.front.reversed(), upper.front.reversed())
    private val back = face("back", Plane(Frame.WORLD.copy(origin = Vec3.Z * height)), true, upper.rear, lower.rear)
    val bevel = upper.bevel
    val side = upper.rim
    val body = Body(listOf(front, back) + listOf(upper, lower).flatMap { listOf(it.bevel, it.notch, it.stop, it.rim) })
}
