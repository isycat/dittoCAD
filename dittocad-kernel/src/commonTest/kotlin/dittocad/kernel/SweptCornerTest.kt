package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.segment
import dittocad.kernel.blend.shortenedAt
import dittocad.kernel.blend.sweptCorner
import dittocad.kernel.check.area
import dittocad.kernel.construct.CylinderTrim
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesMeeting
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SweptCornerTest {
    private val fit = Tolerance.DEFAULT
    private val knots = List(3) { 0.0 } + List(3) { 1.0 }
    private val radius = 0.5
    private val outline = listOf(Vec3(-1.0, 0.0, 3.1), Vec3.Z * 4.0, Vec3(1.0, 0.0, 4.0), Vec3(1.0, 0.0, 2.0), Vec3(-1.0, 0.0, 2.0))
    private val control = listOf(outline.first(), Vec3(-0.5, 0.0, 4.05), outline[1])

    private fun next(i: Int) = (i + 1) % outline.size

    private inner class Cap(private val r: Double) {
        val surface = Cylinder(Frame.WORLD, r)
        private val trim = CylinderTrim(surface, Vec3.Y, fit.linear)
        val corners = outline.map { Vertex(trim.point(it)) }

        private fun side(i: Int): Coedge {
            val a = corners[i]
            val b = corners[next(i)]
            if (i == 0) {
                val path = assertNotNull(trim.trim(BSplineCurve(2, knots, control)))
                return Coedge(Edge(path, path.from, path.to, a, b), true)
            }
            if (a.position.x == b.position.x) return Coedge(segment(a, b), true)
            val arc = Circle(Frame.WORLD.copy(origin = Vec3.Z * a.position.z), r)
            fun angle(v: Vertex) = atan2(v.position.y, v.position.x)
            val x = angle(a)
            val y = angle(b)
            return if (x < y) Coedge(Edge(arc, x, y, a, b), true) else Coedge(Edge(arc, y, x, b, a), false)
        }

        val loop = Loop(outline.indices.map(::side))
    }

    private val low = Cap(5.0)
    private val high = Cap(6.0)
    private val rails = low.corners.zip(high.corners) { a, b -> Coedge(segment(a, b), true) }
    private val walls = outline.indices.map { i ->
        val rim = Loop(listOf(low.loop.coedges[i], rails[next(i)], high.loop.coedges[i].reversed(), rails[i].reversed()))
        val surface = if (i == 0) {
            val row = control.map { listOf(it, it + Vec3.Y * 7.0) }
            BSplineSurface(2, 1, knots, listOf(0.0, 0.0, 1.0, 1.0), row)
        } else {
            Plane(Frame(outline[i], (outline[next(i)] - outline[i]).normalized(), Vec3.Y))
        }
        Face(surface, true, listOf(rim), FaceName("wall$i"))
    }
    private val part = Body(
        walls + Face(low.surface, false, listOf(low.loop.reversed()), FaceName("low")) +
            Face(high.surface, true, listOf(high.loop), FaceName("high")),
    )

    @Test
    fun chooseTheContactNearestTheCornerWhenTheOffsetCrossesTwice() {
        val volume = checkedProperties(part).volume
        val made = Blends.fillet(part, listOf(rails[1].edge), radius, "round").orThrow()
        assertTrue(checkedProperties(made).volume > volume)
        val patch = made.faces.single { (it.surface as? Cylinder)?.radius == radius }
        val rounded = patch.surface as Cylinder
        val foot = patch.edges.single { edge -> made.facesOn(edge).any { it.name == walls.first().name } }
        val x = foot.midpoint.x
        // At x = -0.05 the tangent of z = 4 - 0.1x - x² is horizontal.
        assertTrue(x > -0.05 && x < 0.0)
        val slope = -0.1 - 2 * x
        val centre = rounded.frame.origin
        assertEquals(4.0 + radius, centre.z, fit.linear)
        assertEquals(x - radius * slope / sqrt(1 + slope * slope), centre.x, fit.linear)
        assertTrue(patch.area() > 0.0)
    }

    @Test
    fun shorteningTheLandPreservesTheLongArc() {
        val ring = Circle(Frame.WORLD, 2.0)
        val a = Vertex(ring.point(0.0))
        val b = Vertex(ring.point(1.5 * PI))
        val edge = Edge(ring, 0.0, 1.5 * PI, a, b)
        val first = assertNotNull(edge.shortenedAt(a, Vertex(ring.point(PI / 8)), fit.linear))
        val last = assertNotNull(edge.shortenedAt(b, Vertex(ring.point(1.25 * PI)), fit.linear))
        assertEquals(PI / 8, first.start, fit.angular)
        assertEquals(edge.end, first.end)
        assertEquals(edge.start, last.start)
        assertEquals(1.25 * PI, last.end, fit.angular)
    }

    @Test
    fun onlyTheTwoCylindersAndBothWallsMeetTheNewArc() {
        for (count in listOf(10, 1000)) {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "box$it").faces }
            val body = Body(part.faces + far)
            var seen = 0
            val made = sweptCorner(body, rails[1].edge, radius, "round", fit) { bounds ->
                body.facesMeeting(bounds, fit.linear).also { seen += it.size }
            }
            assertNotNull(made)
            assertEquals(4, seen)
            assertEquals(body.faces.size + 1, made.faces.size)
        }
    }
}
