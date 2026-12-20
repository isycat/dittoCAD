package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.ReachedFloor
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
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
import kotlin.math.acos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class ReachedFloorTest {
    private val distance = 1.5
    private val tolerance = Tolerance.DEFAULT
    private val part = FloorSlot(round = true)

    @Test
    fun aBevelThatReachesPastTheFloorFollowsItsWalls() {
        // Integrate (r - 3.5) r over the lens and the circular segment in polar coordinates.
        for ((slot, removed) in listOf(part to 1.629434598, FloorSlot(round = false) to 0.194092333)) {
            val body = slot.body
            val before = checkedProperties(body).volume
            val result = Blends.chamfer(body, listOf(slot.rim), distance, "cut").orThrow()
            val made = assertNotNull(ReachedFloor(body, tolerance).made(slot.rim, distance, "cut"))
            assertEquals(removed, before - checkedProperties(result).volume, tolerance.linear * before)
            assertEquals(removed, before - checkedProperties(made).volume, tolerance.linear * before)
            assertEquals(body.faces.size, made.faces.size)
            val bevel = assertNotNull(made.faceCalled(FaceName("cut[floor|wall]")))
            val cone = assertIs<Cone>(bevel.surface)
            assertEquals(0.0, cone.signedDistance(Vec3(slot.radius - distance, 0.0, 1.0)), tolerance.linear)
            assertEquals(0.0, cone.signedDistance(Vec3(slot.radius, 0.0, 1.0 + distance)), tolerance.linear)
            assertNull(made.faceCalled(FaceName("floor")))
            assertSame(slot.top, made.faceCalled(slot.top.name))
        }
    }

    @Test
    fun aConcaveBevelFillsToTheOuterWall() {
        val slot = FloorSlot(round = false)
        val fill = 0.5
        val before = checkedProperties(slot.body).volume
        val result = Blends.chamfer(slot.body, listOf(slot.high), fill, "cut").orThrow()
        val bevel = assertNotNull(result.faceCalled(FaceName("cut[back|floor]")))
        val plane = assertIs<Plane>(bevel.surface)
        assertIs<Ellipse>(bevel.edges.single { it.curve !is Line }.curve)
        assertEquals(0.0, plane.signedDistance(Vec3(slot.radius, 0.0, 0.6)), tolerance.linear)
        // Integrate 2 (5.4 - x) sqrt(25 - x²) from 4.9 to 5.
        assertEquals(0.061144419, checkedProperties(result).volume - before, tolerance.linear * before)
        assertNull(result.faceCalled(FaceName("floor")))
        assertSame(slot.top, result.faceCalled(slot.top.name))
        val cutter = ReachedFloor(slot.body, tolerance)
        assertNull(cutter.fill(slot.high, 0.05, "short"))
        assertNull(cutter.fill(slot.high, slot.height, "past"))
    }

    @Test
    fun aPartialFloorAndACutReachingTheTopNeedOtherTrims() {
        val bevel = ReachedFloor(part.body, tolerance)
        assertNull(bevel.made(part.rim, part.depth / 2, "short"))
        assertNull(bevel.made(part.rim, part.height, "past"))
        assertNull(bevel.made(part.top.edges.single(), distance, "ring"))
    }

    @Test
    fun aBlockInTheRecessStopsTheFill() {
        val slot = FloorSlot(round = false)
        val block = box(0.02, 0.02, 0.02, Vec3(4.95, 0.0, 0.7), "block")
        val group = Body(slot.body.faces + block.faces)
        assertNull(ReachedFloor(group, tolerance).fill(slot.high, 0.5, "cut"))
    }

    @Test
    fun onlyFacesMeetingTheSweptFloorAreAsked() {
        fun visits(count: Int, slot: FloorSlot, cut: (ReachedFloor) -> Body?): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(10.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(slot.body.faces + others.flatMap { it.faces })
            val far = others.last().faces.last()
            var asked = 0
            val bevel = ReachedFloor(group, tolerance) { swept, margin ->
                group.facesMeeting(swept, margin).also { asked += it.size }
            }
            val made = assertNotNull(cut(bevel))
            assertSame(far, made.faceCalled(far.name))
            return asked
        }
        val slot = FloorSlot(round = false)
        for (size in listOf(10, 1000)) {
            assertEquals(3, visits(size, part) { it.made(part.rim, distance, "cut") })
            assertEquals(3, visits(size, slot) { it.fill(slot.high, 0.5, "cut") })
        }
    }
}

private class FloorSlot(private val round: Boolean) {
    val radius = 5.0
    val height = 4.0
    val depth = 1.0
    private val back = radius - depth * depth / (2 * radius)
    private val angle = acos(back / radius)
    private val base = Frame.WORLD
    private val upper = base.copy(origin = Vec3.Z * height)
    private val notch = base.copy(origin = Vec3.Z)
    private val inside = base.copy(origin = Vec3.X * radius)

    private fun line(a: Vertex, b: Vertex): Edge {
        val delta = b.position - a.position
        return Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b)
    }

    private inner class Post(turn: Double) {
        val low = Vertex(Circle(base, radius).point(turn))
        val high = Vertex(low.position + Vec3.Z)
        val edge = line(low, high)
    }

    private val left = Post(-angle)
    private val right = Post(angle)
    private val outer = Edge(Circle(base, radius), angle, 2 * PI - angle, right.low, left.low)
    val rim = Edge(Circle(notch, radius), -angle, angle, left.high, right.high)
    private val upperRim = Circle(upper, radius)
    private val tip = Vertex(upperRim.point(0.0))
    private val ring = Edge(upperRim, 0.0, 2 * PI, tip, tip)

    private fun behind(a: Vertex, b: Vertex): Edge {
        val face = inside.copy(origin = inside.origin + Vec3.Z * a.position.z)
        val start = (PI + angle) / 2
        return if (round) Edge(Circle(face, depth), start, 2 * PI - start, a, b) else line(a, b)
    }

    private val low = behind(right.low, left.low)
    val high = behind(right.high, left.high)
    private val support = if (round) Cylinder(inside, depth) else Plane(Frame.fromZ(Vec3.X * back, Vec3.X))
    private val side = Loop(listOf(Coedge(outer, true), Coedge(left.edge, true), Coedge(rim, true), Coedge(right.edge, false)))
    private val slot = Loop(listOf(Coedge(low, false), Coedge(right.edge, true), Coedge(high, true), Coedge(left.edge, false)))
    private val roof = Loop(listOf(Coedge(rim, false), Coedge(high, false)))
    private val sole = Loop(listOf(Coedge(outer, false), Coedge(low, true)))
    private val cap = Loop(listOf(Coedge(ring, true)))
    val top = Face(Plane(upper), true, listOf(cap), FaceName("top"))
    val body = Body(
        listOf(
            top,
            Face(Cylinder(base, radius), true, listOf(side, cap.reversed()), FaceName("wall")),
            Face(support, !round, listOf(slot), FaceName("back")),
            Face(Plane(notch), false, listOf(roof), FaceName("floor")),
            Face(Plane(base), false, listOf(sole), FaceName("base")),
        ),
    )
}
