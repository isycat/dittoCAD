package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.onSlotWall
import dittocad.kernel.construct.openMitre
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Pipe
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
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MitredSlotTest {
    private val fit = Tolerance.DEFAULT
    private val bore = Cylinder(Frame.WORLD, 2.0)
    private val outer = Cylinder(Frame.WORLD, 6.0)
    private val height = 4.0
    private val apex = 2.5
    private val shoulder = 1.0
    private val lip = 0.375
    private val half = PI / 6
    private val offset = apex * sin(half) - lip
    private val limit = half - asin(offset / bore.radius)
    private val major = outer.radius - shoulder
    private val both = listOf(1.0, -1.0)
    private val picked = FaceName("outside1.0")

    private fun line(a: Vertex, b: Vertex): Edge {
        val span = b.position - a.position
        return Edge(Line(a.position, span.normalized()), 0.0, span.length, a, b)
    }

    private fun loop(sign: Double, vararg edges: Edge): Loop {
        val path = edges.fold(emptyList<Coedge>()) { uses, e ->
            val start = uses.lastOrNull()?.endVertex ?: e.startVertex
            uses + Coedge(e, e.startVertex === start)
        }
        return Loop(if (sign > 0) path else path.asReversed().map { Coedge(it.edge, !it.forward) })
    }

    private fun trace(first: Surface, second: Surface, end: Double, guide: (Double) -> Vec3): IntersectionCurve {
        val path = Meeting(first, second).trace(0.0..end, false, guide)
        return IntersectionCurve(first, second, path)
    }

    private inner class Cap(val sign: Double) {
        val z = Vec3.Z * sign
        val top = z * height
        val shoulderCentre = z * (height - shoulder)
        val lipCentre = z * (height - lip)
        val flat = Plane(Frame.WORLD.copy(origin = top))
        val turn = Torus(Frame.WORLD.copy(origin = shoulderCentre), major, shoulder)
        val back = Vertex(top - Vec3.X * major)
        val inside = Vertex(top - Vec3.X * bore.radius)
        val outside = Vertex(shoulderCentre - Vec3.X * outer.radius)
        val corner = Vertex(lipCentre + Vec3.X * apex)
        val side = line(back, inside)
        val curve = Circle(Frame(shoulderCentre - Vec3.X * major, -Vec3.X, z), shoulder)
        val arc = Edge(curve, 0.0, PI / 2, outside, back)
        val ellipse = Ellipse(Frame(lipCentre + Vec3.X * (offset / sin(half)), Vec3.X, z), lip / sin(half), lip)
        val stop = acos((bore.radius * sin(half) - offset) / lip)
        val mitre = Edge(ellipse, 0.0, stop, corner, Vertex(ellipse.point(stop)))
    }

    private inner class Side(val sign: Double) {
        val normal = Vec3(sin(half), -sign * cos(half), 0.0)
        val tangent = Vec3(cos(half), sign * sin(half), 0.0)
        val frame = Frame(Vec3.X * apex, tangent, Vec3.Z * sign)
        val wall = Plane(frame)
        val centre = Plane(frame.copy(origin = frame.origin - normal * lip))
        val roll = Cylinder(Frame.WORLD.copy(origin = spot(outer.radius - lip)), lip)
        fun spot(size: Double) = normal * offset + tangent * sqrt(size * size - offset * offset)
    }

    private inner class Lip(val side: Side, val cap: Cap) {
        val sign = side.sign * cap.sign
        val tag = "${side.sign}.${cap.sign}"
        val cylinder = Cylinder(Frame(cap.lipCentre + side.normal * offset, side.normal, cap.z), lip)
        val turn = Torus(cap.turn.frame, major, shoulder - lip)
        val spine = trace(turn, side.centre, PI / 2) { t ->
            side.spot(major + turn.minor * cos(t)) + cap.shoulderCentre + cap.z * (turn.minor * sin(t))
        }
        val pipe = Pipe(spine, lip, side.wall, -PI)
        val top = section(spine.knots.last(), cap.z)
        val low = section(spine.knots.first(), side.spot(outer.radius - lip).normalized())
        val wall = contact(side.wall, low.startVertex, top.startVertex)
        val host = contact(cap.turn, low.endVertex, top.endVertex)
        val front = Vertex(side.spot(bore.radius) + cap.top)
        val shelf = line(front, top.endVertex)
        val slot = line(cap.corner, top.startVertex)
        val along = trace(bore, cylinder, limit) { t ->
            val h = bore.radius * sin(half - t) - offset
            Vec3(cos(t), side.sign * sin(t), 0.0) * bore.radius + cap.lipCentre + cap.z * sqrt(lip * lip - h * h)
        }
        val stop = Edge(along, along.knots.first(), along.knots.last(), cap.mitre.endVertex, front)
        val across = arc(major, cap.top, top.endVertex, cap.back)
        val end = arc(outer.radius, cap.shoulderCentre, low.endVertex, cap.outside)
        val cut = arc(bore.radius, cap.top, front, cap.inside)

        private fun section(t: Double, n: Vec3): Edge {
            val centre = spine.point(t)
            val curve = Circle(Frame(centre, side.normal, (n - side.normal * (side.normal dot n)).normalized()), lip)
            val angle = acos(side.normal dot n)
            return Edge(curve, 0.0, angle, Vertex(curve.point(0.0)), Vertex(curve.point(angle)))
        }

        private fun arc(r: Double, centre: Vec3, a: Vertex, b: Vertex): Edge {
            val curve = Circle(Frame(centre, Vec3.X, Vec3.Y * side.sign), r)
            return Edge(curve, curve.parameter(a.position), PI, a, b)
        }

        private fun contact(surface: Surface, a: Vertex, b: Vertex) =
            Edge(ContactCurve(spine, surface), spine.knots.first(), spine.knots.last(), a, b)

        fun faces() = listOf(
            Face(cap.flat, cap.sign > 0, listOf(loop(sign, across, cap.side, cut, shelf)), FaceName("cap$tag")),
            Face(cap.turn, true, listOf(loop(sign, end, cap.arc, across, host)), FaceName("turn$tag")),
            Face(cylinder, true, listOf(loop(sign, slot, top, shelf, stop, cap.mitre)), FaceName("rim$tag")),
            Face(pipe, true, listOf(loop(sign, host, top, wall, low)), FaceName("pipe$tag")),
        )
    }

    private fun stock(): Body {
        val caps = both.map(::Cap)
        val spine = line(caps.last().corner, caps.first().corner)
        val back = line(caps.last().outside, caps.first().outside)
        val lips = both.map { sign ->
            val side = Side(sign)
            caps.map { Lip(side, it) }
        }
        val flanks = lips.flatMap { (a, b) ->
            val sign = a.side.sign
            val start = line(b.low.endVertex, a.low.endVertex)
            val finish = line(b.low.startVertex, a.low.startVertex)
            val wall = loop(sign, finish, a.wall, a.slot, spine, b.slot, b.wall)
            val outside = loop(sign, back, a.end, start, b.end)
            val fillet = loop(sign, start, a.low, finish, b.low)
            a.faces() + b.faces() + listOf(
                Face(a.side.wall, true, listOf(wall), FaceName("wall$sign")),
                Face(outer, true, listOf(outside), FaceName("shell$sign")),
                Face(a.side.roll, true, listOf(fillet), FaceName("outside$sign")),
            )
        }
        val hole = both.mapIndexed { i, sign ->
            val (a, b) = lips.map { it[i] }
            loop(sign, a.stop, a.cut, b.cut, b.stop)
        }
        return Body(flanks + Face(bore, false, hole, FaceName("bore")))
    }

    private fun sectionArea(size: Double): Double {
        val angle = half - asin(apex * sin(half) / size)
        return (PI - angle) * size * size + apex * size * sin(angle) - PI * bore.radius * bore.radius
    }

    private fun volume(error: Double): Double {
        val shift = apex * sin(half)
        val r = outer.radius
        val length = PI / 2
        val bend = 2 * PI + 2 * shift / sqrt(major * major - shift * shift)
        val greatest = shoulder * (PI * r * r + 6 * PI * r * shoulder + bend * shoulder * shoulder)
        // The midpoint error per shoulder is at most the maximum second derivative times the cubed span over 24 n².
        val count = ceil(sqrt(greatest * length * length * length / (12 * error))).toInt()
        val step = length / count
        val cap = (0 until count).sumOf { i ->
            val x = shoulder * cos((i + 0.5) * step)
            sectionArea(major + x) * x * step
        }
        return 2 * ((height - shoulder) * sectionArea(r) + cap)
    }

    @Test
    fun bothSidesMeetInTheSharpLineAgain() {
        val body = stock()
        assertTrue(BodyCheck.findings(body).isEmpty(), BodyCheck.findings(body).take(4).toString())
        val round = assertNotNull(Rounds.roundOf(body, picked))
        val result = Shells.moveFace(body, picked, round.closesAt + lip).orThrow()
        assertTrue(BodyCheck.findings(result).isEmpty())
        assertTrue(result.faceNamed(FaceName("bore")) === body.faceNamed(FaceName("bore")))
        val error = fit.linear * PI * outer.radius * outer.radius
        assertEquals(volume(error / 2), MassProperties.of(result).volume, error)
        val wall = assertNotNull(result.faceNamed(FaceName("wall1.0")))
        val other = assertNotNull(result.faceNamed(FaceName("wall-1.0")))
        val shared = wall.edges.single { other in result.facesOn(it) }
        assertEquals(2 * height, shared.startVertex.position.distanceTo(shared.endVertex.position), fit.linear)
        assertEquals(apex, shared.midpoint.x, fit.linear)
        assertEquals(0.0, shared.midpoint.y, fit.linear)
        assertTrue(result.faces.none { it.surface is Pipe || (it.surface as? Cylinder)?.radius == lip })
    }

    @Test
    fun onlyTheClosingMoveReadsBothFlanks() {
        val body = stock()
        val by = assertNotNull(Rounds.roundOf(body, picked)).closesAt
        assertTrue(openMitre(body, picked, -by, fit) == null)
        assertTrue(openMitre(body, picked, by / 2, fit) == null)

        fun reads(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(body.faces + others.flatMap { it.faces })
            var read = 0
            val result = openMitre(group, picked, by, fit) { face -> group.facesBeside(face).also { read += it.size } }
            val made = assertNotNull(result)
            val away = others.last().faces.last()
            assertTrue(made.faceNamed(away.name) === away)
            val wall = assertNotNull(made.faceNamed(FaceName("wall1.0")))
            assertEquals(2 * height, wall.edges.maxOf { it.startVertex.position.distanceTo(it.endVertex.position) }, fit.linear)
            return read
        }

        val small = reads(10)
        assertTrue(small > 0)
        assertEquals(small, reads(1000))
    }

    @Test
    fun aBulgingSplineIsNotPartOfTheRound() {
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val wall = Plane(Frame.WORLD)
        fun band(width: Double) = BSplineSurface(
            1,
            1,
            knots,
            knots,
            listOf(listOf(Vec3.X, Vec3.Y), listOf(Vec3.X + Vec3.Z * width, Vec3.Y + Vec3.Z * width)),
        )
        assertTrue(band(lip).onSlotWall(wall, lip, fit))
        assertFalse(band(3 * lip).onSlotWall(wall, lip, fit))
    }
}
