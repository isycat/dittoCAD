package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.GrooveRing
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GrooveRingTest {
    private val radius = 3.0
    private val height = 5.0
    private val bevel = 1.35
    private val bore = 0.125
    private val step = 0.9
    private val wall = 1.0
    private val cutter = 0.6
    private val grooves = 8
    private val fit = Tolerance.DEFAULT
    private val flat = radius - bevel

    private fun blank(): Body {
        val turning = Profile.polygon(
            listOf(
                Vec2(bore, 0.0),
                Vec2(step, 0.0),
                Vec2(step, -wall),
                Vec2(flat, -wall),
                Vec2(flat, 0.0),
                Vec2(radius, bevel),
                Vec2(radius, height - bevel),
                Vec2(flat, height),
                Vec2(bore, height),
            ),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(turning, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "blank").orThrow()
    }

    private fun knurled(): Body {
        val tools = List(grooves) { i ->
            val theta = 2 * PI * i / grooves
            val place = Vec3(radius * cos(theta), radius * sin(theta), 0.0)
            Solids.cylinder(cutter, height, "tool$i", Frame(place, Vec3.X, Vec3.Y)).orThrow()
        }
        return Booleans.subtract(blank(), Body(tools.flatMap { it.faces })).orThrow()
    }

    private fun land(stock: Body): Face = stock.faces.first { face ->
        val side = face.surface as? Cylinder
        side != null && face.forward && abs(side.radius - radius) < fit.linear
    }

    // Integrate height times radius up to the nearest groove, subtracting both triangular bevels.
    private fun slice(angle: Double): Double {
        val reach = cutter + wall
        val out = radius * sin(angle)
        val r = radius * cos(angle) - sqrt(reach * reach - out * out)
        val end = flat + wall * (1 - sqrt(2.0))
        val hole = bore + wall
        val both = (r - end) * (r - end) * (2 * r + end) / 3
        return (height - 2 * wall) * (r * r - hole * hole) / 2 - both
    }

    private fun volume(): Double {
        fun middle(pieces: Int) = (0 until pieces).sumOf { i -> slice((i + 0.5) * PI / (grooves * pieces)) } * (2 * PI / pieces)
        var pieces = 1
        var last = middle(pieces)
        while (true) {
            pieces *= 2
            val next = middle(pieces)
            if (abs(next - last) < fit.linear) return next
            last = next
        }
    }

    @Test
    fun groovesMeetBeforeTheOpeningAndTheThinSleeveCloses() {
        val stock = knurled()
        val made = Shells.shell(stock, wall, setOf(land(stock).name), "shell", fit).orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertEquals(volume(), MassProperties.of(stock).volume - MassProperties.of(made).volume, fit.linear)
    }

    @Test
    fun aSurvivingLandStillNeedsAnOpening() {
        val stock = knurled()
        val small = cutter / 2
        assertNull(GrooveRing(stock, small, fit).hollow(setOf(land(stock).name), "shell"))
    }

    private fun reads(stock: Body, count: Int): Int {
        val remote = List(count) { i ->
            val at = Frame.WORLD.copy(origin = Vec3(height * (i + 1), 0.0, 0.0))
            Solids.box(Vec3(wall, wall, wall), "box$i", at).orThrow()
        }
        val assembly = Body(stock.faces + remote.flatMap { it.faces })
        var seen = 0
        val ring = GrooveRing(assembly, wall, fit) { face ->
            seen++
            assembly.facesBeside(face)
        }
        val made = assertNotNull(ring.hollow(setOf(land(stock).name), "shell"))
        assertTrue(remote.all { box -> box.faces.all { face -> made.faceCalled(face.name) === face } })
        assertEquals(volume(), MassProperties.of(assembly).volume - MassProperties.of(made).volume, fit.linear)
        return seen
    }

    @Test
    fun theRingReadsTheSameNeighboursBesideUnrelatedSolids() {
        val stock = knurled()
        val small = reads(stock, 10)
        assertTrue(small > 0)
        assertEquals(small, reads(stock, 1000))
    }
}
