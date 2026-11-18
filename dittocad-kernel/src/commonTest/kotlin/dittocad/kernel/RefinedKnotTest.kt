package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.refined
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A finer net asked for a rounding away from a knot written twice, as a rational round's quarters are: the knot is
 * that one, and the surface keeps its slope there. Written as a knot of its own it bounded a piece a rounding long,
 * along which the slope came out a million times too steep, and a corner patch fitted so had no normal at its middle
 * (on the Wasm build, where the middle was found exactly there).
 */
class RefinedKnotTest {
    private val bent = BSplineSurface(
        2,
        1,
        listOf(0.0, 0.0, 0.0, 0.5, 0.5, 1.0, 1.0, 1.0),
        listOf(0.0, 0.0, 1.0, 1.0),
        listOf(
            Vec3(0.0, 0.0, 0.0),
            Vec3(1.0, 0.0, 1.0),
            Vec3(2.0, 0.0, 0.0),
            Vec3(3.0, 0.0, 1.0),
            Vec3(4.0, 0.0, 0.0),
        ).map { listOf(it, it + Vec3(0.0, 1.0, 0.0)) },
    )

    @Test
    fun aKnotARoundingFromOneWrittenTwiceIsThatKnot() {
        val rounding = 0.5 + 1e-16
        val finer = bent.refined(listOf(rounding, 0.25), emptyList())
        assertEquals(listOf(0.0, 0.0, 0.0, 0.25, 0.5, 0.5, 1.0, 1.0, 1.0), finer.knotsU)
        listOf(0.5, 0.5 - 1e-9, 0.5 + 1e-9, 0.1, 0.9).forEach { u ->
            val at = Vec2(u, 0.5)
            assertTrue(finer.point(at).distanceTo(bent.point(at)) <= 1e-12, "the same point at $u")
            val (was, now) = bent.derivatives(at).first to finer.derivatives(at).first
            assertTrue(now.length <= 2 * was.length, "the slope at $u: $now, not $was")
        }
    }
}
