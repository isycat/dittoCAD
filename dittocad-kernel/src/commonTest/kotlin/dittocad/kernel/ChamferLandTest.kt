package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.ChamferLand
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RoundBorders
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChamferLandTest {
    private val distance = 0.5
    private val tolerance = Tolerance.DEFAULT

    @Test
    fun aChamferBridgesTwoFacesAndBothTaperedEnds() {
        listOf(2.0 to 0.07718987, 5.5 to 0.23580448).forEach { (height, change) ->
            val part = Teeth(height)
            val before = checkedProperties(part.body).volume
            part.corners.forEach { edge ->
                val made = Blends.chamfer(part.body, listOf(edge), distance, "cut").orThrow()
                // Height between the two cones integrated over the filled section.
                assertEquals(change, checkedProperties(made).volume - before, tolerance.linear * height * part.radius)
                assertEquals(part.body.faces.size - 3, made.faces.size)
                assertNull(made.faceCalled(FaceName("gap")))
                val label = part.body.facesOn(edge).map { it.name.value }.sorted().joinToString("|", "cut[", "]")
                assertTrue(assertNotNull(made.faceCalled(FaceName(label))).surface is Plane)
            }
        }
    }

    @Test
    fun aFilledValleyCanGrowBeyondTheRimButCannotCrossAnotherWall() {
        val part = Teeth(2.0, 0.0)
        val edge = part.corners.first()
        val made = Blends.chamfer(part.body, listOf(edge), distance, "cut").orThrow()
        val before = checkedProperties(part.body).volume
        assertEquals(0.07718987, checkedProperties(made).volume - before, tolerance.linear * part.height * part.radius)
        assertTrue(made.extent.maxX > part.body.extent.maxX)
        val bevel = assertNotNull(made.faceCalled(FaceName("cut[gap|one-right]")))
        val tip = bevel.edges.maxBy { it.midpoint.x }.midpoint
        val normal = bevel.normalAt(tip)
        val clear = arm(0.12)
        assertTrue(clear.vertices.filter { it.position.z > 0.0 }.all { ((it.position - tip) dot normal) > 0.0 })
        val beside = part.attached(clear)
        val passed = assertNotNull(ChamferLand(beside, tolerance).made(edge, distance, "cut"))
        val expected = checkedProperties(made).volume + checkedProperties(clear).volume
        assertEquals(expected, checkedProperties(passed).volume, tolerance.linear)
        val blocked = arm(0.0)
        assertTrue(blocked.vertices.filter { it.position.z > 0.0 }.all { it.position.x > part.body.extent.maxX })
        assertEquals(Containment.INSIDE, blocked.locate(tip, tolerance))
        val obstructed = part.attached(blocked)
        checkedProperties(obstructed)
        assertNull(ChamferLand(obstructed, tolerance).made(edge, distance, "cut"))
    }

    private fun arm(y: Double): Body {
        val section = Profile.polygon(
            listOf(
                Vec2(2.9, 0.0),
                Vec2(2.9, -0.4),
                Vec2(3.61, -0.4),
                Vec2(3.61, 1.5),
                Vec2(3.55, 1.5),
                Vec2(3.55, -0.2),
                Vec2(3.1, -0.2),
                Vec2(3.1, 0.0),
            ),
        )
        return Solids.extrude(section, Frame(Vec3.Y * y, Vec3.X, Vec3.Z), 0.12, "arm").orThrow()
    }

    @Test
    fun onlyASetbackBeyondBothFacesCanBridgeThem() {
        val part = Teeth(2.0)
        val edit = ChamferLand(part.body, tolerance)
        part.corners.forEach { edge ->
            assertNull(edit.made(edge, distance / 4, "cut"))
            assertNull(edit.made(edge, part.radius, "cut"))
        }
    }

    @Test
    fun aChamferReadsOnlyEdgesOfTheTwoTeeth() {
        val part = Teeth(2.0)
        fun reads(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(2 * part.radius, 2.0 * it, 0.0), "box$it") }
            val group = Body(part.body.faces + others.flatMap { it.faces })
            val distant = others.last().faces.last()
            var visited = 0
            val edit = ChamferLand(group, tolerance) {
                visited++
                assertTrue(it in part.body.edges)
                group.facesOn(it)
            }
            val made = assertNotNull(edit.made(part.corners.first(), distance, "cut"))
            assertSame(distant, made.faceCalled(distant.name))
            return visited
        }
        val count = reads(10)
        assertTrue(count > 0)
        assertEquals(count, reads(1000))
    }
}

private class Teeth(val height: Double, val start: Double = PI / 4) {
    val radius = 3.3
    val rise = 0.2
    val pitch = 2 * PI / 70
    val half = 0.038
    val frame = Frame.WORLD
    val top = frame.copy(origin = Vec3.Z * height)
    val cylinder = Cylinder(frame, radius)
    val low = Cone(frame, radius, 1.0)
    val high = Cone(top, radius, -1.0)
    val borders = RoundBorders(Tolerance.DEFAULT)

    inner class Rail(val angle: Double, h: Double = 0.0) {
        val radial = Vec3(cos(angle), sin(angle), 0.0) * (radius + h)
        val bottom = Vertex(radial + Vec3.Z * h)
        val roof = Vertex(radial + Vec3.Z * (height - h))
        val up = Coedge(Edge(Line(bottom.position, Vec3.Z), 0.0, height - 2 * h, bottom, roof), true)
    }

    inner class Strip(val a: Rail, val b: Rail, name: String) {
        val normal = ((b.radial - a.radial) cross Vec3.Z).normalized()
        val plane = Plane(Frame.fromZ(a.bottom.position, normal))

        fun link(cone: Cone, p: Vertex, q: Vertex): Coedge {
            val curve = assertNotNull(borders.crossing(plane, cone, p, q))
            return assertNotNull(borders.between(curve, p, q))
        }

        val base = link(low, a.bottom, b.bottom)
        val cap = link(high, a.roof, b.roof)
        val loop = Loop(listOf(base, b.up, cap.reversed(), a.up.reversed()))
        val face = Face(plane, true, listOf(loop), FaceName(name))
    }

    inner class Arcs(a: Rail, b: Rail) {
        val finish = if (a.angle < b.angle) b.angle else b.angle + 2 * PI
        val base = Coedge(Edge(Circle(frame, radius), a.angle, finish, a.bottom, b.bottom), true)
        val cap = Coedge(Edge(Circle(top, radius), a.angle, finish, a.roof, b.roof), true)
        val loop = Loop(listOf(base, b.up, cap.reversed(), a.up.reversed()))
        fun face(name: String) = Face(cylinder, true, listOf(loop), FaceName(name))
    }

    inner class Tooth(angle: Double, name: String) {
        val left = Rail(angle - half)
        val center = Rail(angle, rise)
        val right = Rail(angle + half)
        val band = Arcs(left, right)
        val before = Strip(left, center, "$name-left")
        val after = Strip(center, right, "$name-right")
        val bottom = Loop(listOf(band.base, after.base.reversed(), before.base.reversed()))
        val roof = Loop(listOf(before.cap, after.cap, band.cap.reversed()))
        val faces = listOf(
            before.face,
            after.face,
            Face(low, true, listOf(bottom), FaceName("$name-bottom")),
            Face(high, true, listOf(roof), FaceName("$name-top")),
        )
    }

    val first = Tooth(start - pitch / 2, "one")
    val second = Tooth(start + pitch / 2, "two")
    val corners = listOf(first.right.up.edge, second.left.up.edge)
    val gap = Arcs(first.right, second.left)
    val outer = Arcs(second.right, first.left)
    val rims = listOf(first.band, gap, second.band, outer)
    val floor = Face(Plane(frame), false, listOf(Loop(rims.map { it.base }).reversed()), FaceName("bottom"))
    val roof = Face(Plane(top), true, listOf(Loop(rims.map { it.cap })), FaceName("top"))
    val body = Body(first.faces + second.faces + listOf(gap.face("gap"), outer.face("outer"), floor, roof))

    // The top of the foot is an opening in the floor, so the upright belongs to the same shell.
    fun attached(arm: Body): Body {
        val foot = arm.faces.single { face -> face.edges.all { it.midpoint.z == 0.0 } }
        val joined = Face(floor.surface, floor.forward, floor.loops + foot.loops, floor.name)
        return Body(body.faces - floor + joined + (arm.faces - foot))
    }
}
