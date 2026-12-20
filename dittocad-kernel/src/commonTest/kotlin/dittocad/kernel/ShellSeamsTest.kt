package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.construct.SeamShell
import dittocad.kernel.construct.ShellSeams
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShellSeamsTest {
    private val radius = 4.0
    private val height = 6.0
    private val wall = 0.5
    private val fit = Tolerance.DEFAULT
    private val base = Vec3.X * radius
    private val profile = BSplineCurve(1, listOf(0.0, 0.0, height, height), listOf(base, base + Vec3.Z * height), listOf(1.0, 1.0))
    private val failedAt = listOf(base + Vec3.Z * (height / 2))

    @Test
    fun aTrimmedSeamRunsPastItsOldEndsOnTheOffset() {
        val stock = barrel(profile)
        val side = stock.faces.single { it.surface is BSplineSurface }
        val seam = Edge(profile, 0.0, wall / 2, Vertex(base), Vertex(base + Vec3.Z * (wall / 2)))
        val move = ShellSeams(OffsetMove({ -wall }, fit, closing = true), fit)
        val low = Vec3(radius - wall, 0.0, wall)
        val high = low + Vec3.Z * wall
        val continued = assertNotNull(move.goneAlike(seam, side, side, low, high))
        assertTrue(continued is BSplineCurve)
        assertTrue(continued.point(continued.parameter(high)).distanceTo(high) <= fit.linear)
        assertNull(move.goneAlike(seam, side, side, low, high + Vec3.Y * wall))
    }

    private val studHeight = 3.0
    private val studRadius = 2.0

    private fun studded(head: Double): Pair<Body, Face> {
        val stock = barrel(profile)
        val top = assertNotNull(stock.faceNamed(FaceName("top")))
        val frame = Frame(Vec3.Z * height, Vec3.X, Vec3.Y)
        val stud = Solids.cylinder(head, studHeight, "stud", frame).orThrow()
        val low = stud.faces.single { it.surface is Plane && it.normalAt(frame.origin).z < 0.0 }
        val slot = stud.faces.single { it.surface is Plane && it !== low }
        val ring = if (head < radius) top.withLoops(top.loops + low.loops) else low.withLoops(low.loops + top.loops)
        val reach = height + wall * 2
        val extended = BSplineCurve(1, listOf(0.0, 0.0, reach, reach), listOf(base, base + Vec3.Z * reach))
        val full = barrel(extended).faces.single { it.surface is BSplineSurface }.surface
        val shaft = stock.faces.filterNot { it === top }.map {
            if (it.surface is BSplineSurface) Face(full, it.forward, it.loops, it.name) else it
        }
        val made = Body(shaft + ring + stud.faces.filterNot { it === low })
        assertTrue(BodyCheck.findings(made).isEmpty())
        return made to slot
    }

    private fun cavity(head: Double): Double {
        val shaft = radius - wall
        val opening = head - wall
        val shoulder = if (head < radius) height - wall else height + wall
        return PI * (shaft * shaft * (shoulder - wall) + opening * opening * (height + studHeight - shoulder))
    }

    private fun checkHollow(stock: Body, made: Body, slot: Face, head: Double) {
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertEquals(cavity(head), MassProperties.of(stock).volume - MassProperties.of(made).volume, fit.linear)
        val rim = assertNotNull(made.faceNamed(slot.name))
        assertEquals(2, rim.loops.size)
        val hole = rim.loops.last().coedges.single().edge
        assertEquals(head - wall, (hole.curve as Circle).radius, fit.linear)
        assertEquals(2, made.facesOn(hole).size)
    }

    @Test
    fun aShellOpenedOnOneStudKeepsTheShoulderAndTheInsetAtTheOpening() {
        val (stock, slot) = studded(studRadius)
        val made = Shells.shell(stock, wall, setOf(slot.name), "shell", fit).orThrow()
        checkHollow(stock, made, slot, studRadius)
    }

    @Test
    fun underAnOverhangTheMovedSeamReachesPastItsOldTrim() {
        val head = radius + studRadius
        val (stock, slot) = studded(head)
        val made = assertNotNull(SeamShell(stock, fit).hollow(slot, wall, "shell", failedAt))
        checkHollow(stock, made, slot, head)
        val opened = Shells.shell(stock, wall, setOf(slot.name), "shell", fit).orThrow()
        checkHollow(stock, opened, slot, head)
    }

    @Test
    fun intersectingComponentsAndAnOpeningClosedByTheWallAreNotStitched() {
        val (stock, slot) = studded(studRadius)
        val through = box(1.0, 1.0, height + studHeight + wall, Vec3.ZERO, "through")
        val group = Body(stock.faces + through.faces)
        assertNull(SeamShell(group, fit).hollow(slot, wall, "shell", failedAt))
        assertNull(SeamShell(stock, fit).hollow(slot, wall, "shell", listOf(slot.edges.single().midpoint)))
        assertNull(SeamShell(stock, fit).hollow(slot, studRadius, "shell", failedAt))
    }

    @Test
    fun theHollowTouchesOnlyTheConnectedStock() {
        val (stock, slot) = studded(studRadius)
        fun reads(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(stock.faces + others.flatMap { it.faces })
            var read = 0
            val change = SeamShell(group, fit) {
                group.facesBeside(it).also { faces -> read += faces.size }
            }.hollow(slot, wall, "shell", failedAt)
            val made = assertNotNull(change)
            val remote = others.last().faces.last()
            assertTrue(made.faceNamed(remote.name) === remote)
            assertEquals(group.faces.size + stock.faces.size - 1, made.faces.size)
            assertEquals(2, assertNotNull(made.faceNamed(slot.name)).loops.size)
            return read
        }
        val touched = reads(10)
        assertTrue(touched > 0)
        assertEquals(touched, reads(1000))
    }
}
