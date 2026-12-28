package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.area
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RecessLip
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.creasesSince
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecessLipTest {
    private val fit = Tolerance.DEFAULT

    private fun part(): Body {
        fun square(z: Double, half: Double) = LoftSection.Planar(
            Profile.rectangle(2 * half, 2 * half),
            Frame(Vec3(-half, -half, z), Vec3.X, Vec3.Y),
        )
        val block = Solids.box(Vec3(30.0, 30.0, 20.0), "box", Frame.WORLD.copy(origin = Vec3(-15.0, -15.0, 0.0))).orThrow()
        val recess = Solids.loft(listOf(square(-1.0, 7.1), square(10.0, 6.0)), "recess").orThrow()
        val bore = Solids.cylinder(3.0, 22.0, "bore", Frame.WORLD.copy(origin = -Vec3.Z)).orThrow()
        return Booleans.subtract(Booleans.subtract(block, recess).orThrow(), bore).orThrow()
    }

    private fun level(face: Face) = face.surface is Plane && face.edges.all { abs(it.midpoint.z - 10.0) <= fit.linear }

    private fun opened(part: Body, pick: Face) = assertNotNull(DeMorganShell.hollow(part, 0.5, setOf(pick.name), "wall", fit))

    @Test
    fun offsetWallsEndOnOneFlatRingAroundTheBore() {
        val stock = part()
        val made = opened(stock, stock.faces.single(::level))
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertEquals(emptyList(), made.creasesSince(stock))
        val rim = made.faces.single { level(it) && it.loops.all { loop -> loop.coedges.size == 4 } }
        assertEquals(2, rim.loops.size)
        val width = 12.0 + 2.0 * 0.5 * sqrt(1.0 + 0.1 * 0.1)
        assertEquals(width * width - 12.0 * 12.0, rim.area(), 1e-8)
        assertEquals(Containment.OUTSIDE, made.locate(Vec3(5.0, 0.0, 10.0), fit))
        assertEquals(Containment.INSIDE, made.locate(Vec3(6.25, 0.0, 9.5), fit))
    }

    private fun checked(made: Body, pick: Face, count: Int): Int {
        val distant = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (30.0 + 2.0 * i), "far$i") }
        val stock = Body(made.faces + distant.flatMap { it.faces })
        var reads = 0
        val lip = RecessLip(stock, 0.5, fit) { bounds, margin ->
            stock.edgesMeeting(bounds, margin).also { reads += it.size }
        }
        assertNull(lip.trimmed(pick))
        return reads
    }

    @Test
    fun aFinishedLipIsLeftAloneWithoutReadingOtherSolids() {
        val stock = part()
        val pick = stock.faces.single(::level)
        val made = opened(stock, pick)
        val small = checked(made, pick, 10)
        assertTrue(small > 0)
        assertEquals(small, checked(made, pick, 1000))
    }
}
