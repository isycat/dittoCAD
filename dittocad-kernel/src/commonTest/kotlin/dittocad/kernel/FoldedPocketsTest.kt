package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.FoldedPockets
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FoldedPocketsTest {
    private val fit = Tolerance.DEFAULT
    private val thickness = 0.5
    private val reach = 5.0
    private val height = 5.0
    private val length = 12.0
    private val slope = 0.8

    private fun block(): Body {
        val blank = box(18.0, 16.0, 13.0, Vec3(-3.0, -8.0, 0.0))
        val top = height + slope * reach
        val path = listOf(Vec2(-reach, -1.0), Vec2(reach, -1.0), Vec2(reach, top), Vec2(0.0, height), Vec2(-reach, top))
        val frame = Frame(Vec3.ZERO, Vec3.Y, Vec3.Z)
        val tool = Solids.extrude(Profile.polygon(path), frame, length, "pocket").orThrow()
        val cut = Booleans.subtract(blank, tool).orThrow()
        val above = box(1.0, 1.0, 1.0, Vec3(4.0, 0.0, 7.0), "above")
        return Booleans.subtract(cut, above).orThrow()
    }

    @Test
    fun aBoreBesideThePocketCanMeetItsShiftedWall() {
        val radius = 1.0
        val shift = thickness / 2.0
        val y = -reach - radius - shift
        val frame = Frame(Vec3(length / 2.0, y, -1.0), Vec3.X, Vec3.Y)
        val hole = cylinder(radius, 15.0, frame, "hole")
        val stock = Booleans.subtract(block(), hole).orThrow()
        val roof = stock.faces.first { face ->
            val n = face.normalAtMiddleOf(face.edges.first())
            abs(n.y) > fit.angular && abs(n.z) > fit.angular
        }
        val bore = stock.faces.filter { it.surface is Cylinder }.map { it.name }.toSet()
        val opened = FoldedPockets(bore, fit, stock::facesOn)
        assertNull(opened.wall(stock, roof, thickness))
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val body = Body(stock.faces + far)
            var seen = 0
            val pockets = FoldedPockets(emptySet(), fit) { edge -> body.facesOn(edge).also { seen++ } }
            val (_, cut) = assertNotNull(pockets.wall(body, roof, thickness))
            val at = Vec3(length / 2.0, y, height)
            assertEquals(Containment.INSIDE, cut.locate(at + Vec3.Y * radius, fit))
            assertEquals(Containment.OUTSIDE, cut.locate(at, fit))
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun bothSlopesReachTheShiftedEnds() {
        val stock = block()
        val roofs = stock.faces.filter { face ->
            val n = face.normalAtMiddleOf(face.edges.first())
            abs(n.y) > fit.angular && abs(n.z) > fit.angular
        }
        val seed = roofs.first()
        val opened = FoldedPockets(setOf(roofs.last().name), fit, stock::facesOn)
        assertNull(opened.wall(stock, seed, thickness))
        val inside = box(1.0, 1.0, 1.0, Vec3(4.0, 0.0, 1.0), "inside")
        val obstructed = Body(stock.faces + inside.faces)
        val blocked = FoldedPockets(emptySet(), fit, obstructed::facesOn)
        assertNull(blocked.wall(obstructed, seed, thickness))
        val half = reach + thickness
        val low = height + thickness * hypot(1.0, slope)
        val expected = (length + 2.0 * thickness) * half * (2.0 * (low - thickness) + half * slope)
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val body = Body(stock.faces + far)
            var seen = 0
            val pockets = FoldedPockets(emptySet(), fit) { edge -> body.facesOn(edge).also { seen++ } }
            val (owners, cut) = assertNotNull(pockets.wall(body, seed, thickness))
            assertEquals(roofs.toSet(), owners.toSet())
            assertNear(expected, MassProperties.of(cut).volume)
            assertNear(thickness, cut.bounds.min.z)
            val at = Vec3(-thickness / 2.0, reach, height + slope * reach)
            assertEquals(Containment.INSIDE, cut.locate(at, fit))
            assertEquals(Containment.OUTSIDE, cut.locate(Vec3.Z * (low + thickness), fit))
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
