package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.SplitEnds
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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SplitEndsTest {
    private val distance = 0.5
    private val tolerance = Tolerance.DEFAULT
    private val part = SawTeeth()
    private val chosen = part.right.first.edge

    @Test
    fun aChamferExhaustsTheOuterLandAndExtendsTheInnerFlank() {
        val stock = part.body
        val made = Blends.chamfer(stock, listOf(chosen), distance, "cut").orThrow()
        val fit = tolerance.over(stock)
        assertEquals(emptyList(), BodyCheck.findings(stock, fit))
        assertEquals(emptyList(), BodyCheck.findings(made, fit))
        assertTrue(MassProperties.of(made).volume < MassProperties.of(stock).volume)
        assertEquals(stock.faces.size + 1, made.faces.size)
        assertEquals(stock.edges.size + 5, made.edges.size)
        assertTrue(part.right.outer.edge !in made.edges)
        val cap = made.faces.single { it.surface is Ruled }
        val rails = cap.edges.filter { it.curve is NormalFoot }
        val cuts = cap.edges.mapNotNull { it.curve as? SectionAcross }
        assertEquals(2, rails.size)
        assertEquals(4, cuts.size)
        assertEquals(setOf(part.plane, part.tip, part.left.far, part.right.far), cuts.map { it.cutter }.toSet())
        rails.forEach(::checkRail)
    }

    private fun checkRail(rail: Edge) {
        val foot = rail.curve as NormalFoot
        val spine = chosen.curve
        listOf(rail.start, (rail.start + rail.end) / 2, rail.end).forEach { t ->
            val p = foot.point(t)
            assertEquals(distance, p.distanceTo(spine.point(t)), tolerance.linear)
            assertEquals(0.0, (p - spine.point(t)) dot spine.derivative(t).normalized(), tolerance.linear)
            assertEquals(0.0, foot.surface.signedDistance(p), tolerance.linear)
        }
    }

    @Test
    fun bothSidesOfTheValleyLoseTheSameVolume() {
        fun volume(edge: Edge) = MassProperties.of(Blends.chamfer(part.body, listOf(edge), distance, "cut").orThrow()).volume
        assertEquals(volume(chosen), volume(part.left.last.edge), tolerance.linear)
    }

    @Test
    fun aShortSetbackLeavesTheOuterArc() {
        val body = part.body
        val stop = SplitEnds(body, chosen, tolerance)
        assertNull(stop.cut(body.usesOf.getValue(chosen), 0.1, "cut"))
    }

    @Test
    fun theEndSectionsReadTheSameFeetWithDistantBoxes() {
        fun solves(count: Int): Long {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(40.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(part.body.faces + others.flatMap { it.faces })
            val before = RuledWork.feet
            assertNotNull(SplitEnds(group, chosen, tolerance).cut(group.usesOf.getValue(chosen), distance, "cut"))
            return RuledWork.feet - before
        }
        val work = solves(10)
        assertTrue(work > 0)
        assertEquals(work, solves(1000))
    }
}

private class SawTeeth {
    private val pitch = PI / 30
    private val reach = 3 * pitch / 8
    private val rise = 4.0
    private val slope = -2.75
    private val inner = 10.0
    private val radius = 10.4
    private val low = rise + (radius - inner) / slope
    val plane = Plane(Frame.WORLD.copy(origin = Vec3.Z * rise))
    val tip = Cylinder(Frame.WORLD, radius)
    private val cone = Cone(plane.frame, inner, slope)

    private fun polar(angle: Double) = Vec3(cos(angle), sin(angle), 0.0)

    private fun line(a: Vertex, b: Vertex): Coedge {
        val delta = b.position - a.position
        return Coedge(Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b), true)
    }

    private fun arc(a: Vertex, b: Vertex, circle: Circle): Coedge {
        val start = circle.parameter(a.position)
        val end = wrapped(circle.parameter(b.position), start, TWO_PI)
        return Coedge(Edge(circle, start, end, a, b), true)
    }

    private fun flank(a: Vertex, b: Vertex): Coedge {
        val mid = (a.position + b.position) / 2.0
        val p = Vec3(mid.x, mid.y, rise + (Frame.WORLD.offAxis(mid) - inner) / slope)
        return arc(a, b, circleThrough(a.position, p, b.position))
    }

    private fun side(label: String, surface: Surface, vararg uses: Coedge) =
        Face(surface, true, listOf(Loop(uses.toList())), FaceName(label))

    private fun upright(a: Vertex, b: Vertex) = Plane(Frame(a.position, (b.position - a.position).normalized(), Vec3.Z))

    inner class Post(point: Vec3, high: Double) {
        val floor = Vertex(point)
        val top = Vertex(point + Vec3.Z * high)
        val up = line(floor, top)
    }

    inner class Tooth(label: String, start: Double, a: Post, b: Post) {
        private val p = Post(polar(start + reach) * radius, low)
        private val q = Post(polar(start + pitch - reach) * radius, low)
        private val from = line(a.floor, p.floor)
        private val around = arc(p.floor, q.floor, Circle(Frame.WORLD, radius))
        private val to = line(q.floor, b.floor)
        val first = flank(a.top, p.top)
        val last = flank(q.top, b.top)
        val rim = arc(a.top, b.top, Circle(plane.frame, inner))
        val outer = arc(p.top, q.top, Circle(Frame.WORLD.copy(origin = Vec3.Z * low), tip.radius))
        val far = upright(q.floor, b.floor)
        val floor = listOf(from, around, to)
        val sides = listOf(
            side("$label.start", upright(a.floor, p.floor), from, p.up, first.reversed(), a.up.reversed()),
            side("$label.tip", tip, around, q.up, outer.reversed(), p.up.reversed()),
            side("$label.finish", far, to, b.up, last.reversed(), q.up.reversed()),
            side("$label.cone", cone, first, outer, last, rim.reversed()),
        )
    }

    private val origin = Post(Vec3.ZERO, rise)
    private val first = Post(polar(-pitch) * inner, rise)
    private val middle = Post(Vec3.X * inner, rise)
    private val last = Post(polar(pitch) * inner, rise)
    val left = Tooth("left", -pitch, first, middle)
    val right = Tooth("right", 0.0, middle, last)
    private val topStart = line(origin.top, first.top)
    private val topEnd = line(last.top, origin.top)
    private val bottomStart = line(origin.floor, first.floor)
    private val bottomEnd = line(last.floor, origin.floor)
    private val bottom = Loop(listOf(bottomStart) + left.floor + right.floor + bottomEnd)
    private val front = upright(origin.floor, first.floor)
    private val back = upright(last.floor, origin.floor)
    private val rest = listOf(
        Face(Plane(Frame.WORLD), false, listOf(bottom.reversed()), FaceName("base")),
        side("top", plane, topStart, left.rim, right.rim, topEnd),
        side("front", front, bottomStart, first.up, topStart.reversed(), origin.up.reversed()),
        side("back", back, bottomEnd, origin.up, topEnd.reversed(), last.up.reversed()),
    )
    val body = Body(rest + left.sides + right.sides)
}
