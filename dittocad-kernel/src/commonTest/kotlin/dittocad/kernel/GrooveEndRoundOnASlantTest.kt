package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

private const val HALF_WIDTH = 3.5
private const val FLOOR = 5.0
private const val TOP = 10.0
private const val FOOT = 0.3
private const val STEPS = 100

/**
 * The round of a groove's end where the end leans over the groove's floor, the floor's edges rounded before: one ball
 * rolls along the floor, round the floor's rounds and up both sides, its contacts there setbacks off the edge.
 */
class GrooveEndRoundOnASlantTest {
    /** A block with a groove along x, open at its top, its end leaning out by [lean] for each unit of height. */
    private fun grooved(lean: Double): Body {
        val outline = listOf(Vec2(-15.0, 0.0), Vec2(0.0, 0.0), Vec2(TOP * lean, TOP), Vec2(-15.0, TOP))
        val block = Solids.extrude(Profile.polygon(outline), Frame(Vec3(0.0, 0.0, -10.0), Vec3.X, Vec3.Y), 20.0, "block").orThrow()
        val cut = Solids.box(Vec3(50.0, TOP, 2 * HALF_WIDTH), "groove", Frame(Vec3(-25.0, FLOOR, -HALF_WIDTH), Vec3.X, Vec3.Y)).orThrow()
        val sharp = Booleans.subtract(block, cut).orThrow()
        val foot = sharp.edges.filter { edge ->
            val (from, to) = edge.startVertex.position to edge.endVertex.position
            from.y == FLOOR && to.y == FLOOR && from.z == to.z
        }
        return Blends.fillet(sharp, foot, FOOT, "foot").orThrow()
    }

    /** What a round of [radius] takes round one of the floor's rounds: the surface its ball rolls, along x to the end. */
    private fun corner(radius: Double, lean: Double): Double {
        val out = Vec3(1.0, -lean, 0.0) / hypot(1.0, lean)
        val reach = FOOT + radius
        return (0 until STEPS).sumOf { i ->
            val a = (i + 0.5) / STEPS * PI / 2
            val centre = Vec3(-reach * cos(a) * lean - radius * hypot(1.0, lean), -reach * cos(a), reach * sin(a))
            val along = Vec3(lean * sin(a), sin(a), cos(a)) * reach
            val bend = Vec3(lean * cos(a), cos(a), -sin(a)) * reach
            val up = Vec3(0.0, cos(a), -sin(a))
            val turn = acos(out dot up)
            val across = (up - out * (out dot up)) / sin(turn)
            (0 until STEPS).sumOf { j ->
                val t = (j + 0.5) / STEPS * turn
                val way = out * cos(t) + across * sin(t)
                val at = centre + way * radius
                (lean * at.y - at.x) * way.x * radius * (along.length - radius * (bend dot way) / along.length) * turn
            }
        } / (STEPS * STEPS) * PI / 2
    }

    private fun taken(radius: Double, lean: Double): Double {
        val slant = hypot(1.0, lean)
        val turn = acos(-lean / slant)
        val floor = 2 * (HALF_WIDTH - FOOT) * (tan(turn / 2) - turn / 2) * radius * radius
        val square = (1 - PI / 4) * radius * radius
        // The side's round is cut aslant at both ends, by the top and by the lines along x the corner is measured by.
        val middle = radius * (5.0 / 6 - PI / 4) / (1 - PI / 4)
        val sides = 2 * square * ((TOP - FLOOR - FOOT) * slant + (radius - 2 * middle) * lean)
        return 2 * corner(radius, lean) + floor + sides
    }

    private fun assertRounded(radius: Double, lean: Double) {
        val body = grooved(lean)
        val rim = body.edges.filter { edge ->
            val (x, y, z) = edge.midpoint
            abs(x - lean * y) < 1e-9 && y in FLOOR..<TOP && abs(z) < 2 * HALF_WIDTH
        }
        assertEquals(5, rim.size)
        val made = Blends.fillet(body, rim, radius, "round").orThrow()
        assertEquals(emptyList(), BodyCheck.newFindings(made, listOf(body), Tolerance.DEFAULT))
        assertEquals(body.faces.size + rim.size, made.faces.size)
        assertEquals(taken(radius, lean), body.properties.volume - made.properties.volume, 1e-3)
    }

    @Test
    fun theRoundRunsTheShortWayRoundWhereTheEndLeansOut() = listOf(0.3, 0.8).forEach { assertRounded(it, lean = 0.6) }

    @Test
    fun theRoundRunsTheShortWayRoundWhereTheEndLeansBack() = listOf(0.3, 0.8).forEach { assertRounded(it, lean = -0.6) }
}
