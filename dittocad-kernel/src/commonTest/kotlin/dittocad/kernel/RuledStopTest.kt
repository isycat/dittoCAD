package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.RuledStop
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.RuledWork
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.circleThrough
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RuledStopTest {
    private val distance = 0.5
    private val tolerance = Tolerance.DEFAULT
    private val part = CurvedWall()
    private val chosen = part.seam.edge

    @Test
    fun aRailContinuesFromTheFlatToTheRoundWall() {
        val stock = part.body
        val made = Blends.chamfer(stock, listOf(chosen), distance, "cut").orThrow()
        assertTrue(BodyCheck.findings(stock, tolerance.over(stock)).isEmpty())
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertTrue(MassProperties.of(made).volume < MassProperties.of(stock).volume)
        assertEquals(stock.faces.size + 1, made.faces.size)
        assertTrue(part.flatSide.edge !in made.edges)
        val cap = made.faces.single { it.surface is Ruled }
        val rails = cap.edges.filter { it.curve is NormalFoot }
        val cuts = cap.edges.mapNotNull { it.curve as? SectionAcross }
        assertEquals(2, rails.size)
        assertEquals(3, cuts.size)
        assertEquals(setOf(part.plane, part.root, part.tip), cuts.map { it.cutter }.toSet())
        rails.forEach(::checkRail)
    }

    private fun checkRail(rail: Edge) {
        val foot = rail.curve as NormalFoot
        val spine = chosen.curve
        listOf(rail.start, (rail.start + rail.end) / 2, rail.end).forEach { t ->
            val p = foot.point(t)
            val direction = spine.derivative(t).normalized()
            assertEquals(distance, p.distanceTo(spine.point(t)), tolerance.linear)
            assertEquals(0.0, (p - spine.point(t)) dot direction, tolerance.linear)
            assertEquals(0.0, foot.surface.signedDistance(p), tolerance.linear)
        }
    }

    @Test
    fun aShortSetbackDoesNotCrossTheFlat() {
        val body = part.body
        val stop = RuledStop(body, chosen, tolerance)
        assertNull(stop.cut(body.usesOf.getValue(chosen), 0.1, "cut"))
    }

    @Test
    fun unrelatedSolidsAddNoFootSolves() {
        fun solves(count: Int): Long {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(40.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(part.body.faces + others.flatMap { it.faces })
            val before = RuledWork.feet
            assertNotNull(RuledStop(group, chosen, tolerance).cut(group.usesOf.getValue(chosen), distance, "cut"))
            return RuledWork.feet - before
        }
        val work = solves(10)
        assertTrue(work > 0)
        assertEquals(work, solves(1000))
    }
}

private class CurvedWall {
    private val inside = 24.0
    private val shoulder = 25.0
    private val outside = 26.0
    private val rise = 4.0
    private val slope = -6.0
    private val low = rise + (outside - shoulder) / slope
    private val centre = Vec3(17.0, 17.0, 0.0)
    private val wall = Cylinder(Frame.WORLD.copy(origin = centre), 12.0)
    private val radial = Vec3(cos(PI / 6), sin(PI / 6), 0.0)
    val root = Cylinder(Frame.WORLD, inside)
    val tip = Cylinder(Frame.WORLD, outside)
    val plane = Plane(Frame.WORLD.copy(origin = Vec3.Z * rise))

    private fun at(r: Double, h: Double): Vec3 {
        val d = centre.length
        val angle = PI / 4 - acos((d * d + r * r - wall.radius * wall.radius) / (2 * d * r))
        return Vec3(r * cos(angle), r * sin(angle), h)
    }

    private fun line(a: Vertex, b: Vertex): Coedge {
        val delta = b.position - a.position
        return Coedge(Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b), true)
    }

    private fun arc(a: Vertex, b: Vertex, circle: Circle): Coedge {
        val start = circle.parameter(a.position)
        val end = wrapped(circle.parameter(b.position), start, TWO_PI)
        return Coedge(Edge(circle, start, end, a, b), true)
    }

    private fun arc(a: Vertex, b: Vertex, side: Cylinder) =
        arc(a, b, Circle(side.frame.copy(origin = side.frame.origin + Vec3.Z * a.position.z), side.radius))

    private inner class Level(height: Double, outer: Double) {
        val axis = Vertex(Vec3.Z * height)
        val start = Vertex(Vec3(inside, 0.0, height))
        val far = Vertex(at(inside, height))
        val point = Vertex(at(outside, outer))
        val end = Vertex(radial * outside + Vec3.Z * outer)
        val spoke = line(axis, start)
        val base = arc(start, far, root)
        val rim = arc(point, end, tip)
    }

    private val top = Level(rise, low)
    private val floor = Level(0.0, 0.0)
    private val a = Vertex(at(shoulder, rise))
    private val b = Vertex(radial * shoulder + Vec3.Z * rise)
    private val middle = at((shoulder + outside) / 2, (rise + low) / 2)
    val seam = arc(a, top.point, circleThrough(a.position, middle, top.point.position))
    val flatSide = arc(top.far, a, wall)
    private val brim = arc(a, b, Circle(plane.frame, shoulder))
    private val side = arc(floor.far, floor.point, wall)
    private val upper = line(b, top.axis)
    private val slopeEdge = line(top.end, b)
    private val lower = line(floor.end, floor.axis)
    private val centreEdge = line(floor.axis, top.axis)
    private val first = line(floor.start, top.start)
    private val sideEdge = line(floor.far, top.far)
    private val corner = line(floor.point, top.point)
    private val last = line(floor.end, top.end)

    private fun side(label: String, surface: Surface, vararg uses: Coedge) =
        Face(surface, true, listOf(Loop(uses.toList())), FaceName(label))

    private val endPlane = Plane(Frame(Vec3.ZERO, Vec3.Z, radial))
    private val bottom = Loop(listOf(floor.spoke, floor.base, side, floor.rim, lower))

    val body = Body(
        listOf(
            Face(Plane(Frame.WORLD), false, listOf(bottom.reversed()), FaceName("base")),
            side("top", plane, top.spoke, top.base, flatSide, brim, upper),
            side("bevel", Cone(plane.frame, shoulder, slope), seam, top.rim, slopeEdge, brim.reversed()),
            side("root", root, floor.base, sideEdge, top.base.reversed(), first.reversed()),
            side("flank", wall, side, corner, seam.reversed(), flatSide.reversed(), sideEdge.reversed()),
            side("tip", tip, floor.rim, last, top.rim.reversed(), corner.reversed()),
            side("front", Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z)), floor.spoke, first, top.spoke.reversed(), centreEdge.reversed()),
            side("end", endPlane, lower, centreEdge, upper.reversed(), slopeEdge.reversed(), last.reversed()),
        ),
    )
}
