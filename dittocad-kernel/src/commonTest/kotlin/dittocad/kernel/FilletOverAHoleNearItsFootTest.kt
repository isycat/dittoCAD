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

private const val LONG = 30.0
private const val WALL = 8.0
private const val HOLE = 5.0
private const val GAP = 1.0

/**
 * A fillet along the foot of a wall with a round hole through the floor beside it, its rim 1 from the foot at its
 * nearest (Wabeco Plateau rond's Fillet 3 made 1.5: a slot's floor between its end wall and a hole a millimetre from
 * it). Along most of the edge the ball rolls between the floor and the wall; where the hole's rim comes nearer the
 * foot than its contact, the ball rolls on the wall and over the rim. It built an open shell ("a loop does not close").
 */
class FilletOverAHoleNearItsFootTest {
    // A floor with its top at z = 0, a wall 8 high on it for x from -10 to 0, and a hole of radius 5 through the floor
    // whose rim is 1 from the wall's foot at y = 15.
    private val step = Booleans.subtract(
        Booleans.union(
            box(30.0, LONG, 5.0, Vec3(-10.0, 0.0, -5.0), "floor"),
            box(10.0, LONG, WALL, Vec3(-10.0, 0.0, 0.0), "wall"),
        ).orThrow(),
        cylinder(HOLE, 10.0, Frame(Vec3(GAP + HOLE, LONG / 2, -7.0), Vec3.X, Vec3.Y), "hole"),
    ).orThrow()

    private val foot = step.edges.single { edge ->
        val line = edge.curve as? Line
        line != null && abs(line.direction.y) > 0.5 && abs(edge.midpoint.x) < 1e-9 && abs(edge.midpoint.z) < 1e-9
    }

    @Test
    fun aFilletWhoseContactPassesTheHolesRimRollsOverIt() {
        listOf(1.5, 2.5).forEach { radius ->
            val filleted = Blends.fillet(step, listOf(foot), radius, "fillet").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid at $radius")
            // What it adds, slice by slice across the edge: a full fillet's corner where the rim lies past its contact,
            // and under the ball rolled on the wall and over the rim where it does not. Balls over the curved rim are
            // not square to the edge, so this is near, not exact.
            val added = (0 until SLICES).sumOf { k ->
                val y = LONG * (k + 0.5) / SLICES
                val off = y - LONG / 2
                val rim = if (abs(off) < HOLE) GAP + HOLE - sqrt(HOLE * HOLE - off * off) else Double.MAX_VALUE
                if (rim >= radius) radius * radius * (1 - PI / 4) else under(radius, rim)
            } * LONG / SLICES
            assertNear(added, filleted.properties.volume - step.properties.volume, relative = NEAR, what = "what it adds at $radius:")
        }
    }

    /** What a ball of [r] on the wall, passing through the floor's edge [w] out from it, adds across: under its arc. */
    private fun under(r: Double, w: Double): Double {
        val height = sqrt(r * r - (r - w) * (r - w))
        return (0 until STEPS).sumOf { i ->
            val x = w * (i + 0.5) / STEPS
            height - sqrt(r * r - (x - r) * (x - r))
        } * w / STEPS
    }

    private companion object {
        const val SLICES = 3000
        const val NEAR = 3e-3
        const val STEPS = 2000
    }
}
