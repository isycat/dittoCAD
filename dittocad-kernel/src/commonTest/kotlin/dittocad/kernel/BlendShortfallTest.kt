package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Circle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/**
 * A fillet too large to fit says how far short of fitting it fell, as a length that comes to nothing at the largest
 * size that fits: a search for that size steps straight to it rather than halving. A round of a cylinder's top rim
 * rolls its ball inside the cylinder, which it fits only while its radius is no more than the cylinder's.
 */
class BlendShortfallTest {
    @Test
    fun aBallLargerThanTheRoundItRollsInSaysByHowMuch() {
        val post = cylinder(RADIUS, HEIGHT)
        val rim = post.edges.filter { edge -> edge.curve is Circle && edge.startVertex.position.z == HEIGHT }
        for (size in listOf(RADIUS + 1.0, RADIUS + 2.5)) {
            val failed = assertIs<Outcome.Failed>(Blends.fillet(post, rim, size, "f"), "a $size mm round of a $RADIUS mm post")
            val short = assertNotNull(failed.failure.short, "how far short it fell: ${failed.failure.message}")
            assertEquals(size - RADIUS, short, 1e-9, "short by as much as the ball is larger than the post")
        }
    }

    private companion object {
        const val RADIUS = 2.0
        const val HEIGHT = 10.0
    }
}
