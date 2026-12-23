package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet of the foot of one wall of a pocket whose corners are rounded tighter than the fillet's ball: the ball cannot
 * roll into those rounds, but past the ends of its edge it goes on straight, and the rounds and the walls beyond close
 * the hollow under it. The fill stopped at each end of the edge in a flat face standing open in the pocket.
 */
class FillPastItsEdgeTest {
    @Test
    fun aWallsFootFilletFillsThePocketsTighterCornersUpToTheirWalls() {
        val block = box(20.0, 20.0, 10.0, at = Vec3(-10.0, -10.0, -10.0))
        val sharp = Booleans.subtract(block, box(LONG, 6.0, 8.0, at = Vec3(-LONG / 2, 0.0, -DEEP))).orThrow()
        val uprights = sharp.edges.filter { edge ->
            edge.curve is Line && abs(edge.startVertex.position.z - edge.endVertex.position.z) > 1.0 && abs(edge.midpoint.x) < 5.0
        }
        assertEquals(4, uprights.size)
        val body = Blends.fillet(sharp, uprights, CORNER, "corner").orThrow()
        val foot = body.edges.single { it.curve is Line && it.midpoint.distanceTo(Vec3(0.0, 0.0, -DEEP)) < 1e-9 }
        val made = Blends.fillet(body, listOf(foot), SIZE, "foot").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(1, made.faces.count { it.name.value.startsWith("foot") }, "${made.faces.map { it.name }}")
        // Under the ball at each distance from the wall, as long as the pocket is there.
        val added = (0 until STRIPS).sumOf { i ->
            val off = SIZE * (i + 0.5) / STRIPS
            val short = if (off < CORNER) CORNER - sqrt(CORNER * CORNER - (CORNER - off) * (CORNER - off)) else 0.0
            (SIZE - sqrt(SIZE * SIZE - (SIZE - off) * (SIZE - off))) * (LONG - 2 * short) * SIZE / STRIPS
        }
        assertEquals(added, MassProperties.of(made).volume - MassProperties.of(body).volume, 1e-4)
    }

    private companion object {
        const val LONG = 6.0
        const val DEEP = 4.0
        const val CORNER = 0.3
        const val SIZE = 0.5
        const val STRIPS = 20_000
    }
}
