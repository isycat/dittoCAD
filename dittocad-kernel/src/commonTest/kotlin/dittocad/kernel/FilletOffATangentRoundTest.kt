package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet of the foot of a low ramp's side on the round about a post's foot, which runs on smoothly into the plate: the
 * ball leaves the round for the plate, and the ramp's top, run on, cuts its fillet off at both ends.
 */
class FilletOffATangentRoundTest {
    /** A plate, its top at 0, with a post at the origin rounded at its foot, and a ramp up to the post out of the plate. */
    private fun ramped(): Body {
        val plate = Solids.box(Vec3(20.0, 20.0, 2.0), "plate", Frame(Vec3(-10.0, -10.0, -2.0), Vec3.X, Vec3.Y)).orThrow()
        val post = Solids.cylinder(POST, 4.0, "post", Frame(Vec3.ZERO, Vec3.X, Vec3.Y)).orThrow()
        val posted = Booleans.union(plate, post).orThrow()
        val foot = posted.edges.single { edge -> (edge.curve as? Circle)?.let { abs(it.frame.origin.z) <= 1e-9 } == true }
        val rounded = Blends.fillet(posted, listOf(foot), ROUND, "foot").orThrow()
        val side = Profile.polygon(listOf(Vec2(TOP, -1.0), Vec2(TOE, -1.0), Vec2(TOE, 0.0), Vec2(TOP, (TOE - TOP) * SLOPE)))
        val ramp = Solids.extrude(side, Frame(Vec3(0.0, WALL, 0.0), Vec3.X, Vec3.Z), 2 * WALL, "ramp").orThrow()
        return Booleans.union(rounded, ramp).orThrow()
    }

    @Test
    fun theFilletRunsOnOverThePlateToTheRampsTop() {
        val body = ramped()
        val edge = body.edges.single { edge ->
            val faces = body.facesOn(edge)
            faces.any { it.surface is Torus } && edge.midpoint.y < 0.0 &&
                faces.any { it.surface is Plane && abs(it.normalAt(edge.midpoint).y) > 1.0 - 1e-9 }
        }
        val made = Blends.filletMade(body, listOf(edge), BALL, "round").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(emptyList(), made.faces.map { it.name.value }.filter { it.startsWith("round.") })
        // The fillet's two pieces, off the round and off the plate, in place of the ramp's side.
        assertEquals(body.faces.size + 1, made.faces.size)
        val filled = filled()
        assertEquals(filled, MassProperties.of(made).volume - MassProperties.of(body).volume, filled / 200)
    }

    /** The height of the floor, the round about the post or the plate, at [r] from the post's axis, offset by [by] towards the ball. */
    private fun floor(r: Double, by: Double): Double =
        if (r >= POST + ROUND) by else ROUND - sqrt((ROUND - by) * (ROUND - by) - (POST + ROUND - r) * (POST + ROUND - r))

    /** What lies over the floor, under the ramp's top run on and under every ball touching floor and side, by midpoints. */
    private fun filled(): Double {
        val step = 0.01
        val centres = (0..3000).map { -0.5 + it * 0.001 }.map { it to floor(hypot(it, WALL + BALL), BALL) }
        return (0 until 280).sumOf { i ->
            val x = -0.4 + (i + 0.5) * step
            val reach = contact(x)
            val near = centres.filter { abs(it.first - x) < BALL }
            (0 until 50).sumOf { j ->
                val out = (j + 0.5) * step
                val r = hypot(x, WALL + out)
                val under = near.minOf { (at, height) ->
                    val left = BALL * BALL - (at - x) * (at - x) - (BALL - out) * (BALL - out)
                    if (left > 0.0) height - sqrt(left) else Double.MAX_VALUE
                }
                if (out < reach) maxOf(0.0, minOf(under, (TOE - x) * SLOPE) - floor(r, 0.0)) * step * step else 0.0
            }
        }
    }

    /** How far off the side the balls touch the floor at [x]: straight out from the post through the ball's centre, on the round. */
    private fun contact(x: Double): Double {
        val feet = (0..3000).map { -0.5 + it * 0.001 }.map { at ->
            val r = hypot(at, WALL + BALL)
            val out = if (r >= POST + ROUND) 1.0 else (POST + ROUND - (POST + ROUND - r) * ROUND / (ROUND - BALL)) / r
            at * out to (WALL + BALL) * out - WALL
        }
        return feet.minBy { abs(it.first - x) }.second
    }

    private companion object {
        const val POST = 0.3
        const val ROUND = 2.0
        const val BALL = 0.5
        const val WALL = 1.2365
        const val TOP = 1.0
        const val TOE = 2.3195
        const val SLOPE = 0.0453
    }
}
