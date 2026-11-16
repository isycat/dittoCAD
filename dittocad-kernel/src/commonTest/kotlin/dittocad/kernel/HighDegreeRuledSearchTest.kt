package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

private const val DEGREE = 6
private const val STEPS = 37
private const val TALL = 4.0
private const val OFF = 0.3
private const val FOUND = 1e-9

/**
 * A wall of high degree along u and straight along v, as a writer sweeps a servo's or a screw's flank: a search for a
 * point off it starts on the line between two of its spread along v, not at one of them, and asking which of the spread
 * the start was found none and threw (a public servo file and four motor screws failed to read).
 */
class HighDegreeRuledSearchTest {
    private val wall = run {
        val curve = (0..DEGREE).map { i -> Vec3(i.toDouble(), 1.5 * sin(i * 1.3), 0.0) }
        BSplineSurface(
            DEGREE,
            1,
            List(DEGREE + 1) { 0.0 } + List(DEGREE + 1) { 1.0 },
            listOf(0.0, 0.0, 1.0, 1.0),
            curve.map { listOf(it, it + Vec3.Z * TALL) },
        )
    }

    @Test
    fun everyPointBesideAWallOfHighDegreeIsFoundAtItsFoot() {
        (0..STEPS).forEach { k ->
            val uv = Vec2(k.toDouble() / STEPS, ((k * 7) % STEPS).toDouble() / STEPS)
            val (on, normal) = wall.point(uv) to wall.normal(uv)
            listOf(OFF, -OFF).forEach { off ->
                val found = wall.point(wall.parameters(on + normal * off))
                assertTrue(found.distanceTo(on) <= FOUND, "${on + normal * off} is found at $found, its foot $on")
            }
        }
    }
}
