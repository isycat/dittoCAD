package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LONG = 30.0
private const val WALL = 3.0
private const val RADIUS = 5.0

/**
 * A fillet along the foot of a wall lower than its radius (report 162, KB-28): the ball that rolls on the floor and the
 * wall would touch the wall above its top, so it rolls on the floor and over the wall's top edge. The wall's face is gone under the fillet, whose cylinder runs through the top edge and meets the wall's top
 * there; never refused.
 */
class FilletOverLowWallTest {
    // A floor 30 deep, its top at z = 0 for x from 0 to 20, and a wall 3 high on it for x from -10 to 0.
    private val step = Booleans.union(
        box(30.0, LONG, 5.0, Vec3(-10.0, 0.0, -5.0), "floor"),
        box(10.0, LONG, WALL, Vec3(-10.0, 0.0, 0.0), "wall"),
    ).orThrow()

    private val foot = step.edges.single { edge ->
        val line = edge.curve as? Line
        line != null && abs(line.direction.y) > 0.5 && abs(edge.midpoint.x) < 1e-9 && abs(edge.midpoint.z) < 1e-9
    }

    @Test
    fun theOutsideRoundEndsAtTheWallsFoot() {
        val top = step.edges.single { it.midpoint.distanceTo(Vec3(0.0, LONG / 2, WALL)) < 1e-9 }
        val made = Blends.filletMade(step, listOf(top), RADIUS, "fillet").orThrow()
        val reach = sqrt(WALL * (2 * RADIUS - WALL))
        val round = made.faces.single { it.surface is Cylinder }
        val centre = (round.surface as Cylinder).frame.origin
        assertNear(-reach, centre.x)
        assertNear(WALL - RADIUS, centre.z)
        assertTrue(round.edges.any { it.midpoint.distanceTo(foot.midpoint) < 1e-9 })
        assertEquals(emptyList(), BodyCheck.findings(made))
    }

    @Test
    fun aFilletTallerThanItsWallRollsOverTheWallsTopEdge() {
        val filleted = Blends.fillet(step, listOf(foot), RADIUS, "fillet").orThrow()
        // The ball touches the floor at x = c and passes through the top edge (0, 3): c² + (r - h)² = r².
        val c = sqrt(2 * RADIUS * WALL - WALL * WALL)
        val round = filleted.faces.single { it.surface is Cylinder }
        val cylinder = round.surface as Cylinder
        assertNear(RADIUS, cylinder.radius, what = "the fillet's radius:")
        assertNear(Vec3(c, 0.0, RADIUS), cylinder.frame.origin.let { Vec3(it.x, 0.0, it.z) }, what = "its axis:")
        assertTrue(
            filleted.faces.none { face ->
                val plane = face.surface as? Plane
                plane != null && abs(plane.signedDistance(Vec3(0.0, 1.0, 1.0))) < 1e-9 && abs(plane.frame.z.x) > 0.5
            },
            "the wall's face is gone under the fillet",
        )
        // What it adds across: under the arc from (c, 0) up to (0, h), integrated, along the wall's length.
        val across = (0 until STEPS).sumOf { i ->
            val x = c * (i + 0.5) / STEPS
            RADIUS - sqrt(RADIUS * RADIUS - (x - c) * (x - c))
        } * c / STEPS
        assertNear(step.properties.volume + across * LONG, filleted.properties.volume, relative = 1e-6, what = "volume:")
        assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid")
    }

    private companion object {
        const val STEPS = 200_000
    }
}
