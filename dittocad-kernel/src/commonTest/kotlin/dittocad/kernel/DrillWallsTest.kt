package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.DrillWalls
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DrillWallsTest {
    private val radius = 4.0
    private val height = 10.6
    private val bevel = 0.1
    private val root = 3.4
    private val round = 0.1
    private val near = 8.9
    private val far = 9.3
    private val hole = 0.5
    private val wall = 1.0
    private val fit = Tolerance.DEFAULT
    private val zero = Vec2(0.0, 0.0)

    private fun blank(): Body {
        val section = ProfileLoop.Path(
            zero,
            listOf(
                Segment.LineTo(Vec2(radius - bevel, 0.0)),
                Segment.LineTo(Vec2(radius, bevel)),
                Segment.LineTo(Vec2(radius, near - round)),
                Segment.LineTo(Vec2(root, near - round)),
                Segment.ArcTo(Vec2(root - round, near), Vec2(root, near), false),
                Segment.LineTo(Vec2(root - round, far)),
                Segment.ArcTo(Vec2(root, far + round), Vec2(root, far), false),
                Segment.LineTo(Vec2(radius, far + round)),
                Segment.LineTo(Vec2(radius, height)),
                Segment.LineTo(Vec2(0.0, height)),
                Segment.LineTo(zero),
            ),
        )
        val frame = Frame(Vec3.ZERO, Vec3.Y, Vec3.Z)
        return Solids.revolve(Profile(section), frame, Axis2(zero, Vec2(0.0, 1.0)), 2 * PI, "shaft").orThrow()
    }

    private fun drilled(offset: Double = 0.0): Body {
        val at = Frame(Vec3(-height, offset, radius), Vec3.Y, Vec3.Z)
        val pin = Solids.cylinder(hole, 2 * height, "pin", at).orThrow()
        return Booleans.subtract(blank(), pin).orThrow()
    }

    private fun opening(shaft: Body) = setOf(shaft.faces.single { it.surface is Cone }.name)

    // Integral of the squared radius from the middle of the enlarged groove round.
    private fun roll(h: Double): Double {
        val r = round + wall
        val swept = h * sqrt(r * r - h * h) + r * r * asin(h / r)
        return (root * root + r * r) * h - h * h * h / 3 - root * swept
    }

    private fun turned(): Double {
        val r = radius - wall
        val a = round + wall
        val reach = sqrt(a * a - (root - r) * (root - r))
        val before = r * r * (near - reach - wall)
        val between = (root - a) * (root - a) * (far - near)
        return PI * (before + roll(reach) + between + roll(height - wall - far))
    }

    // Slices of two perpendicular cylinders are rectangles with both chord lengths known.
    private fun removed(): Double {
        val r = radius - wall
        val a = hole + wall
        fun sum(n: Int) = (0 until n).sumOf { i ->
            val theta = PI * (i + 0.5) / (2 * n)
            val h = a * sin(theta)
            val side = a * cos(theta)
            side * side * sqrt(r * r - h * h)
        } * (4 * PI / n)
        var pieces = 1
        var last = sum(pieces)
        while (true) {
            pieces *= 2
            val next = sum(pieces)
            if (abs(next - last) < fit.linear) return next
            last = next
        }
    }

    @Test
    fun aGrooveRoundReachesPastTheShoulderAndTheCrossHoleWidens() {
        val shaft = drilled()
        val made = Shells.shell(shaft, wall, opening(shaft), "shell", fit).orThrow()
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertEquals(turned() - removed(), MassProperties.of(shaft).volume - MassProperties.of(made).volume, fit.linear)
    }

    @Test
    fun aChamferStillReachingTheHollowIsNotClosed() {
        val shaft = drilled()
        val small = bevel / 2
        assertNull(DrillWalls(shaft, small, fit).hollow(opening(shaft), "shell"))
    }

    @Test
    fun anOffCentreHoleDoesNotBecomeADiameter() {
        val shaft = drilled(hole)
        assertNull(DrillWalls(shaft, wall, fit).hollow(opening(shaft), "shell"))
    }

    private fun visits(shaft: Body, count: Int): Int {
        val boxes = List(count) { i ->
            val place = Frame.WORLD.copy(origin = Vec3(height * (i + 1), 0.0, 0.0))
            Solids.box(Vec3(wall, wall, wall), "box$i", place).orThrow()
        }
        val assembly = Body(shaft.faces + boxes.flatMap { it.faces })
        var seen = 0
        val drill = DrillWalls(assembly, wall, fit) { face ->
            seen++
            assembly.facesBeside(face)
        }
        val made = assertNotNull(drill.hollow(opening(shaft), "shell"))
        assertTrue(boxes.all { box -> box.faces.all { face -> made.faceCalled(face.name) === face } })
        assertEquals(turned() - removed(), MassProperties.of(assembly).volume - MassProperties.of(made).volume, fit.linear)
        return seen
    }

    @Test
    fun onlyTheDrilledShaftProvidesNeighbours() {
        val shaft = drilled()
        val small = visits(shaft, 10)
        assertTrue(small > 0)
        assertEquals(small, visits(shaft, 1000))
    }
}
