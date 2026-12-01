package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.OverRims
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val LONG = 10.0
private const val RADIUS = 3.0

/**
 * A fillet along the foot of a wall with a window through it above the fillet's contact (Wabeco Pièce tournante's
 * Fillet 3 resized, where the wall's edges beside a short foot run off at a slant): the ball rolls between the floor and
 * the wall clear of the window, an ordinary fillet. The window's top edge was taken for a rim the ball rolls over, as
 * the contact lies past the plane of the window's top, though not past the edge itself, which is above it.
 */
class FilletBelowAWindowTest {
    // A floor with its top at z = 0, a wall 10 high on it for x from -10 to 0, and a window through the wall from z = 6
    // to z = 8, for y from 3 to 7.
    private val step = Booleans.subtract(
        Booleans.union(
            box(20.0, LONG, 5.0, Vec3(-10.0, 0.0, -5.0), "floor"),
            box(10.0, LONG, 10.0, Vec3(-10.0, 0.0, 0.0), "wall"),
        ).orThrow(),
        box(12.0, 4.0, 2.0, Vec3(-11.0, 3.0, 6.0), "window"),
    ).orThrow()

    private val foot = step.edges.single { edge ->
        val line = edge.curve as? Line
        line != null && abs(line.direction.y) > 0.5 && abs(edge.midpoint.x) < 1e-9 && abs(edge.midpoint.z) < 1e-9
    }

    @Test
    fun aFilletBelowAWindowIsAnOrdinaryFillet() {
        val filleted = Blends.fillet(step, listOf(foot), RADIUS, "fillet").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid")
        val corner = RADIUS * RADIUS * (1 - PI / 4)
        assertNear(step.properties.volume + corner * LONG, filleted.properties.volume, relative = 1e-9, what = "volume:")
        // Where the plain fillet cannot be made, the window's top is still no rim of its ball.
        assertNull(OverRims.of(step, listOf(foot), RADIUS, "fillet", Tolerance.DEFAULT), "no rim the ball rolls over")
    }
}
