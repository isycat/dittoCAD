package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val BOSS = 15.0
private const val HALF = 2.0
private const val DEPTH = 20.0

/**
 * A rib standing out of a round boss, both flush on top (Wabeco Boitier's Fillet 5 resized): the round on the rib's top
 * edge ends at the boss. Its contact on the top crosses the boss's circle inside the rib, short of the corner where the
 * rib's side meets the boss, so the boss's top edge runs on round the circle past that corner to meet it, and the
 * round's end is cut by the boss's wall.
 */
class RibRoundIntoABossTest {
    private val step = Booleans.union(
        Solids.cylinder(BOSS, DEPTH, "boss", Frame(Vec3(0.0, 0.0, -DEPTH), Vec3.X, Vec3.Y)).orThrow(),
        box(20.0, 2 * HALF, DEPTH, Vec3(10.0, -HALF, -DEPTH), "rib"),
    ).orThrow()

    private val edge = step.edges.single { edge ->
        edge.curve is Line && abs(edge.midpoint.z) < 1e-9 && abs(edge.midpoint.y - HALF) < 1e-9
    }

    @Test
    fun aRibsTopRoundEndsOnTheBossAndItsTopEdgeRunsOnToMeetIt() {
        listOf(0.4, 0.7, 1.0).forEach { radius ->
            val filleted = Blends.fillet(step, listOf(edge), radius, "round").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid at $radius")
            // Nothing of the round lies inside the boss.
            val round = filleted.faces.filter { it.name.value.startsWith("round") }
            val points = round.flatMap { face ->
                face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position, it.midpoint) }
            }
            assertTrue(points.all { sqrt(it.x * it.x + it.y * it.y) >= BOSS - 1e-7 }, "the round stops at the boss: $points")
            assertNear(step.properties.volume - taken(radius), filleted.properties.volume, relative = 1e-9, what = "volume at $radius:")
        }
    }

    /**
     * What the round of [radius] takes: the corner its arc leaves at each height y across the rib's side, its depth
     * r(1 - cos θ) at y = 2 - r + r sin θ, from the boss's wall out to the rib's end at x = 30. By Simpson's rule in θ.
     */
    private fun taken(radius: Double): Double {
        val steps = 2000
        val at = { theta: Double ->
            val y = HALF - radius + radius * sin(theta)
            radius * (1 - cos(theta)) * (30.0 - sqrt(BOSS * BOSS - y * y)) * radius * cos(theta)
        }
        val h = PI / 2 / steps
        return h / 3 * (0..steps).sumOf { k ->
            at(k * h) * if (k == 0 || k == steps) {
                1.0
            } else if (k % 2 == 1) {
                4.0
            } else {
                2.0
            }
        }
    }
}
