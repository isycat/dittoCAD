package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.BetweenRings
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TorusSection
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
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BetweenRingsTest {
    private val major = 6.0
    private val minor = 2.0
    private val reach = major - minor
    private val length = 20.0
    private val miss = 0.0002

    private class Span(val curve: Curve, val start: Double, val end: Double) {
        fun use(a: Vertex, b: Vertex): Coedge = if (start < end) {
            Coedge(Edge(curve, start, end, a, b), true)
        } else {
            Coedge(Edge(curve, end, start, b, a), false)
        }
    }

    // One end of a bar with a rectangular notch along the edge where the two planes meet.
    private fun outline(origin: Vec3, along: Vec3, fitted: Boolean): List<Coedge> {
        val level = if (fitted) 0.04 else minor / 2
        val angle = asin(level / minor)
        val radius = major - minor * cos(angle)
        val bottom = Circle(Frame(origin, -Vec3.X, along), reach)
        val wall = TorusSection(origin, -Vec3.Z, Vec3.X, along, major, minor)
        val ledge = Circle(Frame(origin + Vec3.Z * level, along, Vec3.X), radius)
        val upright = Circle(Frame(origin + along * major, -along, Vec3.Z), minor)
        val cap = Circle(Frame(origin + Vec3.Z * minor, along, -Vec3.X), major)
        val spans = listOf(
            Span(bottom, 0.0, if (fitted) acos((miss - reach) / reach) else PI),
            if (fitted) trim(origin, along, radius, level) else Span(wall, PI, PI + angle),
            Span(ledge, asin((if (fitted) reach - miss / 4 else reach) / radius), 0.0),
            Span(upright, angle, PI / 2),
            Span(cap, 0.0, asin(reach / major)),
            Span(wall.copy(toward = -Vec3.X), 3 * PI / 2, PI),
        )
        val points = spans.map { Vertex(it.curve.point(it.start)) }
        return spans.mapIndexed { i, span -> span.use(points[i], points[(i + 1) % points.size]) }
    }

    private fun trim(origin: Vec3, along: Vec3, radius: Double, level: Double): Span {
        fun at(r: Double, x: Double) = origin + Vec3.X * x + along * sqrt(r * r - x * x)
        val a = at(reach, reach - miss)
        val b = at(radius, reach - miss / 4)
        val alongWall = (b - a).normalized()
        val angle = PI / 3
        val width = (b - a).length / (1 - cos(angle))
        val frame = Frame(a + alongWall * width, Vec3.Z, -alongWall)
        return Span(Ellipse(frame, level / sin(angle), width), PI / 2, PI / 2 - angle)
    }

    private inner class BarEnd(origin: Vec3, private val along: Vec3, name: String, fitted: Boolean) {
        private val ring = outline(origin, along, fitted)
        private val upper = ring.first().edge
        private val start = Vertex(upper.startVertex.position - Vec3.Z * minor)
        private val end = Vertex(upper.endVertex.position - Vec3.Z * minor)
        private val lower = Circle(Frame(origin - Vec3.Z * minor, -Vec3.X, along), reach)
        private val arc = Coedge(Edge(lower, upper.start, upper.end, start, end), true)
        private val left = Coedge(Edge(Line(start.position, Vec3.Z), 0.0, minor, start, upper.startVertex), true)
        private val right = Coedge(Edge(Line(end.position, Vec3.Z), 0.0, minor, end, upper.endVertex), true)
        private val frame = Frame.fromZ(origin, Vec3.Z, -along)

        private fun loop(path: List<Coedge>) = if (along == Vec3.Y) Loop(path) else Loop(path).reversed()

        val sides = ring.mapIndexed { i, edge ->
            when (i) {
                0 -> listOf(arc)
                1 -> listOf(right, edge)
                ring.lastIndex -> listOf(edge, left.reversed())
                else -> listOf(edge)
            }
        }

        private val base = loop(listOf(ring.first().reversed(), left.reversed(), arc, right))

        val faces = listOf(
            Face(Torus(frame, major, minor, 0.0), true, listOf(loop(ring)), FaceName(name)),
            Face(Cylinder(frame, reach), false, listOf(base), FaceName("$name.base")),
        )
    }

    private fun bar(fitted: Boolean = false): Body {
        val front = BarEnd(Vec3.ZERO, Vec3.Y, "front", fitted)
        val back = BarEnd(Vec3.Y * length, -Vec3.Y, "back", fitted)
        val bars = front.sides.indices.map { i ->
            val start = front.sides[i].first().startVertex
            val end = back.sides[i].first().startVertex
            Edge(Line(start.position, Vec3.Y), 0.0, start.position.distanceTo(end.position), start, end)
        }
        val sides = front.sides.mapIndexed { i, path ->
            val a = path.first().startVertex.position
            val b = path.last().endVertex.position
            val frame = if (i == 1) Frame.fromZ(Vec3.X * reach, Vec3.X) else Frame.fromZ(a, Vec3.Y cross (b - a))
            val near = path.asReversed().map(Coedge::reversed) + Coedge(bars[i], true)
            val loop = Loop(near + back.sides[i] + Coedge(bars[(i + 1) % bars.size], false))
            Face(Plane(frame), true, listOf(loop), FaceName("side$i"))
        }
        return Body(sides + front.faces + back.faces)
    }

    @Test
    fun aFittedContactLeavesTheCylinderAndItsTrimInPlace() {
        val part = bar(fitted = true)
        val made = assertNotNull(BetweenRings(part, Tolerance.DEFAULT).removed(setOf(part.side(2), part.side(3))))
        val barrel = part.facesCalled(FaceName("front.base")).single()
        val retained = made.facesCalled(barrel.name).single()
        assertSame(barrel, retained)
        val rim = barrel.edges.single { it in part.side(1).edges }
        assertSame(rim, retained.edges.single { it in made.side(1).edges })
        val ring = made.facesCalled(FaceName("front")).single()
        val old = part.side(1).edges.single { it.curve is Ellipse && it in ring.edges }
        assertSame(old, made.side(1).edges.single { it === old })
        val section = made.side(1).edges.single { it.curve is BSplineCurve && it in ring.edges }.curve as BSplineCurve
        assertTrue(section.points.all { abs(it.x - reach) <= miss / 4 + Tolerance.DEFAULT.linear })
        assertTrue(BodyCheck.findingsSince(made, listOf(part), Tolerance.DEFAULT).isEmpty())
    }

    private fun Body.side(i: Int) = facesCalled(FaceName("side$i")).single()

    @Test
    fun twoSectionsRunFromTheirInnerContactsToTheNewEdge() {
        val part = bar()
        val made = assertNotNull(BetweenRings(part, Tolerance.DEFAULT).removed(setOf(part.side(2), part.side(3))))
        val shared = made.side(1).edges.single { it in made.side(4).edges }
        assertTrue(shared.curve is Line)
        assertNear(length - 2 * sqrt(major * major - reach * reach), shared.startVertex.position.distanceTo(shared.endVertex.position))
        assertEquals(2, made.side(1).edges.count { it.curve is TorusSection })
        assertEquals(part.faces.size - 2, made.faces.size)
        assertTrue(BodyCheck.findings(made).isEmpty())
    }

    @Test
    fun onlyTheStripAndItsTwoEndsAreRead() {
        val part = bar()
        fun reads(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (length * it), "far$it").faces }
            val group = Body(part.faces + others)
            var seen = 0
            val edit = BetweenRings(group, Tolerance.DEFAULT) { edge -> group.facesOn(edge).also { seen++ } }
            val made = assertNotNull(edit.removed(setOf(part.side(2), part.side(3))))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        val few = reads(10)
        assertTrue(few > 0)
        assertEquals(few, reads(1_000))
    }
}
