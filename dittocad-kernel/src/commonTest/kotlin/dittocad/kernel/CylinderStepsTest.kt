package dittocad.kernel

import dittocad.kernel.construct.CylinderSteps
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CylinderStepsTest {
    private val fit = Tolerance.DEFAULT
    private val radius = 5.0
    private val wall = 0.5
    private val plane = Frame(Vec3.ZERO, Vec3(4.0, 0.0, 1.0).normalized(), Vec3.Y)

    private fun line(a: Vertex, b: Vertex): Coedge {
        val delta = b.position - a.position
        return Coedge(Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b), true)
    }

    private fun ledge(half: Double): Pair<Face, Face> {
        val cut = Ellipse(plane, radius / plane.x.x, radius)
        val angle = asin(half / radius)
        val a = Vertex(cut.point(-angle))
        val b = Vertex(cut.point(angle))
        val seam = Edge(cut, -angle, angle, a, b)
        val c = Vertex(plane.x * 9.0 - Vec3.Y * half)
        val d = Vertex(plane.x * 9.0 + Vec3.Y * half)
        val slab = Loop(listOf(Coedge(seam, false), line(a, c), line(c, d), line(d, b)))
        val up = Vec3.Z * 2.0
        val e = Vertex(a.position + up)
        val f = Vertex(b.position + up)
        val top = Edge(cut.copy(frame = plane.copy(origin = up)), -angle, angle, e, f)
        val ring = Loop(listOf(Coedge(seam, true), line(b, f), Coedge(top, false), line(e, a)))
        val side = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), radius)
        return Face(Plane(plane), true, listOf(slab), FaceName("step")) to Face(side, true, listOf(ring), FaceName("side"))
    }

    @Test
    fun anInclinedLedgeEndsOnTheInsetCylinderBetweenBothRails() {
        val (face, side) = ledge(2.0)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val stock = Body(listOf(face, side) + others)
            var seen = 0
            val steps = CylinderSteps(emptySet(), wall, fit) { stock.facesOn(it).also { seen++ } }
            val tool = assertNotNull(steps.tool(face, "ledge"))
            checkedProperties(tool)
            for (y in listOf(-1.5, 0.0, 1.5)) {
                val inner = radius - wall
                val x = sqrt(inner * inner - y * y)
                val p = Vec3(x, y, (x * plane.x.z - wall / 2) / plane.x.x)
                assertEquals(Containment.BOUNDARY, tool.locate(p, fit))
                assertEquals(Containment.INSIDE, tool.locate(p + plane.x * 0.1, fit))
                assertEquals(Containment.OUTSIDE, tool.locate(p - plane.x * 0.1, fit))
            }
            seen
        }
        assertEquals(listOf(1, 1), counts)
    }

    @Test
    fun theCylinderMustBeKeptAndMeetBothRails() {
        val (face, side) = ledge(2.0)
        val stock = Body(listOf(face, side))
        assertNull(CylinderSteps(setOf(side.name), wall, fit, stock::facesOn).tool(face, "open"))
        val (wide, ring) = ledge(radius - wall / 2)
        assertNull(CylinderSteps(emptySet(), wall, fit, Body(listOf(wide, ring))::facesOn).tool(wide, "wide"))
    }
}
