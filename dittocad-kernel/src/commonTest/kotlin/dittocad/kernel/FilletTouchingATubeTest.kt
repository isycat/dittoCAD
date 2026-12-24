package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

private const val TUBE = 16.0
private const val THICK = 2.0
private const val REACH = 40.0
private const val FIRST = 0.9
private const val SECOND = 1.4

/** Two fillets along a plate's long lower edges, wider together than the plate, where its under side only touches a tube. */
class FilletTouchingATubeTest {
    private val step = Booleans.union(
        Solids.cylinder(TUBE, 3 * REACH / 2, "tube", Frame(Vec3(-REACH / 2, 0.0, 0.0), Vec3.Y, Vec3.Z)).orThrow(),
        box(THICK, REACH, TUBE / 2, Vec3(0.0, -REACH, -TUBE), "plate"),
    ).orThrow()

    private fun Body.lowerEdge(x: Double): Edge = edges.single { edge ->
        val along = abs(edge.startVertex.position.y - edge.endVertex.position.y)
        abs(edge.midpoint.x - x) < 1e-9 && abs(edge.midpoint.z + TUBE) < 1e-9 && along > REACH / 2
    }

    @Test
    fun aFilletOverAnotherEndsOnTheTubeItsEdgeTouches() {
        val once = Blends.fillet(step, listOf(step.lowerEdge(THICK)), FIRST, "first").orThrow()
        val twice = Blends.fillet(once, listOf(once.lowerEdge(0.0)), SECOND, "second").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(twice), "a sound solid")
        assertEquals(once.faces.size, twice.faces.size, "the second fillet in the under side's place, and no wall of a cutter")
        assertNear(taken(), MassProperties.of(once).volume - MassProperties.of(twice).volume, relative = 1e-4, what = "taken:")
    }

    /** What the second fillet takes: its corner less what the first took, each line of it as long as from the plate's end to the tube. */
    private fun taken(): Double {
        val step = SECOND / STEPS
        val middles = List(STEPS) { (it + 0.5) * step }
        return middles.sumOf { x ->
            middles.sumOf { up ->
                val outside = square(SECOND - x) + square(SECOND - up) > square(SECOND)
                val left = up > FIRST || x < THICK - FIRST || square(x - THICK + FIRST) + square(FIRST - up) < square(FIRST)
                if (outside && left) REACH - sqrt(square(TUBE) - square(TUBE - up)) else 0.0
            }
        } * step * step
    }

    private fun square(a: Double): Double = a * a

    private companion object {
        const val STEPS = 4000
    }
}
