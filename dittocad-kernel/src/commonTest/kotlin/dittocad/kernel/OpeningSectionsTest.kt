package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.OpeningSections
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class OpeningSectionsTest {
    private val asked = Tolerance.DEFAULT
    private val root = 0.125
    private val drop = root * (1 + root)
    private val fit = asked.copy(linear = 2 * root + asked.linear)
    private val mouth = FaceName("opening")
    private val stock = box(2.0, 1.0, 2.0, name = "stock")

    private fun line(a: Vertex, b: Vertex): Coedge {
        val delta = b.position - a.position
        return Coedge(Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b), true)
    }

    private fun face(name: String, surface: Surface, vararg uses: Coedge) = Face(surface, true, listOf(Loop(uses.toList())), FaceName(name))

    private fun wedge(reverse: Boolean): Body {
        val rise = Vec3.Y - Vec3.Z * drop
        val profile = listOf(Vec3.ZERO, Vec3(1.0, 0.0, 0.5), Vec3(2.0, 0.0, 2.0))
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val rows = (if (reverse) profile.asReversed() else profile).map { listOf(it, it + rise) }
        val wall = BSplineSurface(2, 1, knots, listOf(0.0, 0.0, 1.0, 1.0), rows)
        val o = Vertex(profile.first())
        val p = Vertex(rise)
        val a = Vertex(Vec3.X * 2.0)
        val b = Vertex(a.position + Vec3.Y)
        val c = Vertex(profile.last())
        val d = Vertex(c.position + rise)
        fun rail(i: Int, x: Vertex, y: Vertex): Coedge {
            val curve = BSplineCurve(2, knots, rows.map { it[i] })
            return if (reverse) Coedge(Edge(curve, 0.0, 1.0, y, x), false) else Coedge(Edge(curve, 0.0, 1.0, x, y), true)
        }
        val op = line(o, p)
        val pb = Coedge(Edge(Line(b.position, -Vec3.X), 0.0, 2.0, b, p), false)
        val ab = line(a, b)
        val oa = line(o, a)
        val ac = line(a, c)
        val bd = line(b, d)
        val cd = line(c, d)
        val oc = rail(0, o, c)
        val pd = rail(1, p, d)
        val top = Loop(listOf(oc, cd, pd.reversed(), op.reversed()))
        val faces = listOf(
            face(mouth.value, Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.X)), op, pb, ab.reversed(), oa.reversed()),
            face("front", Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z)), oa, ac, oc.reversed()),
            face("back", Plane(Frame(b.position, Vec3.Z, Vec3.X)), pb.reversed(), pd, bd.reversed()),
            face("end", Plane(Frame(a.position, Vec3.Y, Vec3.Z)), ab, bd, cd.reversed(), ac.reversed()),
            Face(wall, !reverse, listOf(top), FaceName("curve")),
        )
        return Body(faces)
    }

    @Test
    fun anObliqueCutRetainsTheProfileAndEndsExactlyOnTheOpening() {
        for (reverse in listOf(false, true)) {
            val body = wedge(reverse)
            assertTrue(BodyCheck.findings(body, asked).isNotEmpty())
            val made = OpeningSections(stock, body, fit, asked).trimmed(setOf(mouth))
            val floor = assertNotNull(made.faceCalled(mouth))
            val cut = floor.edges.single { it.curve is BSplineCurve }
            assertTrue((cut.curve as BSplineCurve).points.all { abs(it.z) <= asked.linear })
            val point = Vec3.X * (2 * root) + Vec3.Y
            assertTrue(listOf(cut.startVertex, cut.endVertex).any { it.position.distanceTo(point) <= asked.linear })
            assertTrue(BodyCheck.findings(made, asked).isEmpty())
            assertSame(made, OpeningSections(stock, made, fit, asked).trimmed(setOf(mouth)))
            assertSame(body, OpeningSections(body, body, fit, asked).trimmed(setOf(mouth)))
        }
    }

    @Test
    fun onlyTheOffPlaneCornerNeedsItsIncidentEdges() {
        val wedge = wedge(false)
        listOf(10, 1000).forEach { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "box$it").faces }
            val body = Body(wedge.faces + far)
            var seen = 0
            val fixed = OpeningSections(stock, body, fit, asked) {
                seen++
                body.edgesEnding(it)
            }.trimmed(setOf(mouth))
            assertEquals(1, seen)
            assertSame(far.last(), fixed.faceCalled(far.last().name))
            assertTrue(BodyCheck.findings(fixed, asked).isEmpty())
        }
    }
}
