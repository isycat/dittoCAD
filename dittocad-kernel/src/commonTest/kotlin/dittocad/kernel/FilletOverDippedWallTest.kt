package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LONG = 30.0
private const val WALL = 8.0
private const val RADIUS = 5.0
private const val SCOOP = 7.0
private const val LOWEST = 3.0

/**
 * A fillet along the foot of a wall whose top dips in the middle of its length, lower there than the fillet's radius:
 * a scoop across the wall's top (Wabeco Plateau rond, a fillet round a boss beside a countersink). Along most of the
 * edge the ball rolls between the floor and the wall; where the wall dips below its contact, the ball's contact comes
 * to the wall's top twice, and between the two it rolls on the floor and over the scoop's edge, as it does over a wall
 * lower than its radius all along ([FilletOverLowWallTest]). It was refused: "a fillet whose ball comes to the top of
 * face N more than once along its edge is not built yet".
 */
class FilletOverDippedWallTest {
    // A floor with its top at z = 0, a wall 8 high on it for x from -10 to 0, and a scoop across the wall's top whose
    // lowest line is 3 high at y = 15.
    private val step = Booleans.subtract(
        Booleans.union(
            box(30.0, LONG, 5.0, Vec3(-10.0, 0.0, -5.0), "floor"),
            box(10.0, LONG, WALL, Vec3(-10.0, 0.0, 0.0), "wall"),
        ).orThrow(),
        cylinder(SCOOP, 14.0, Frame(Vec3(-12.0, LONG / 2, LOWEST + SCOOP), Vec3.Y, Vec3.Z), "scoop"),
    ).orThrow()

    private val foot = step.edges.single { edge ->
        val line = edge.curve as? Line
        line != null && abs(line.direction.y) > 0.5 && abs(edge.midpoint.x) < 1e-9 && abs(edge.midpoint.z) < 1e-9
    }

    @Test
    fun aFilletWhoseWallDipsBelowItsContactRollsOverTheDip() {
        val filleted = Blends.fillet(step, listOf(foot), RADIUS, "fillet").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid")
        // Where the wall is lowest, the ball passes through the scoop's lowest point.
        val bottom = Vec3(0.0, LONG / 2, LOWEST)
        val rolled = filleted.faces.filter { it.name.value.startsWith("fillet") && abs(it.surface.signedDistance(bottom)) < 1e-6 }
        assertEquals(1, rolled.size, "one face of the fillet runs through the scoop's lowest point")
        assertEquals(2, filleted.faces.count { it.name.value.startsWith("wall.side1") }, "the wall's side is left either side of the dip")
        // What it adds, slice by slice across the edge: a full fillet's corner where the wall stands above its contact,
        // and under the ball rolled over the wall's top where it does not. Balls over the curved dip are not square to
        // the edge, so this is near, not exact: within 0.13% of the volume no ball rolled on the floor clear of the wall
        // reaches, found on a fine grid. A fillet made as if the wall stood whole adds 5.7% more.
        val added = (0 until SLICES).sumOf { k ->
            val y = LONG * (k + 0.5) / SLICES
            val off = y - LONG / 2
            val top = if (abs(off) < SCOOP) minOf(WALL, LOWEST + SCOOP - sqrt(SCOOP * SCOOP - off * off)) else WALL
            if (top >= RADIUS) RADIUS * RADIUS * (1 - PI / 4) else under(top)
        } * LONG / SLICES
        assertNear(added, filleted.properties.volume - step.properties.volume, relative = NEAR, what = "what it adds:")
    }

    /** What a ball rolled on the floor and over a wall top [h] high adds across: under its arc from the floor to the top. */
    private fun under(h: Double): Double {
        val c = sqrt(2 * RADIUS * h - h * h)
        return (0 until STEPS).sumOf { i ->
            val x = c * (i + 0.5) / STEPS
            RADIUS - sqrt(RADIUS * RADIUS - (x - c) * (x - c))
        } * c / STEPS
    }

    private companion object {
        const val SLICES = 3000
        const val NEAR = 3e-3
        const val STEPS = 2000
    }
}
