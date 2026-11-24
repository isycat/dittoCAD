package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.RuledWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A chamfer's face along a rim whose section changes along it, a slanted top meeting a round upright in an ellipse:
 * each point of its two cuts is a search, and a trace across the face asks
 * for its points, its bends and its parameters again and again. The searches counted for each ask stay within what
 * the ask needs, whatever the machine.
 */
class RuledRailWorkTest {
    private val slant = 15.0 * PI / 180.0
    private val top = Plane(Frame(Vec3.ZERO, Vec3(cos(slant), 0.0, sin(slant)), Vec3.Y))
    private val upright = Cylinder(Frame.WORLD, RADIUS)
    private val rim = Ellipse(Frame(Vec3.ZERO, Vec3(cos(slant), 0.0, sin(slant)), Vec3.Y), RADIUS / cos(slant), RADIUS)

    /** The cut on [surface] beside the rim, on the side toward [inside] from the rim's point at the start. */
    private fun cut(surface: dittocad.kernel.geometry.Surface, inside: Vec3) = listOf(1.0, -1.0)
        .map { NormalFoot(rim, surface, DISTANCE, it) }
        .first { ((it.point(0.0) - rim.point(0.0)) dot inside) > 0.0 }

    private val face = Ruled(cut(top, -Vec3.X), cut(upright, -Vec3.Z))

    /** Points a little off the face along a run across it, as a trace steps. */
    private val steps = (0 until STEPS).map { k ->
        val uv = Vec2(START + k * STEP, 0.3 + 0.4 * k / STEPS)
        face.point(uv) + face.normal(uv) * OFF
    }

    private fun feet(work: () -> Unit): Long = RuledWork.feet.let { before ->
        work()
        RuledWork.feet - before
    }

    @Test
    fun aBendBoundSolvesEachCutOncePerParameterAndStep() {
        steps.forEach { face.parameters(it) }
        val asked = feet { face.bendBound(steps.last(), REACH) }
        // Five parameters along, each solved on both cuts at the parameter and a small step either side: 30.
        assertTrue(asked <= BOUND_FEET, "a bend bound solved the cuts $asked times")
    }

    @Test
    fun aPointsParametersSolveEachCutFewTimes() {
        face.parameters(steps.first())
        val asked = feet { steps.drop(1).forEach { face.parameters(it) } }
        assertTrue(asked <= PARAMETER_FEET * (STEPS - 1), "${STEPS - 1} points' parameters solved the cuts $asked times")
        steps.forEach { p ->
            val uv = face.parameters(p)
            assertTrue(face.point(uv).distanceTo(p) <= OFF * (1 + 1e-6), "$p is found at its foot on the face")
        }
    }

    private companion object {
        const val RADIUS = 6.0
        const val DISTANCE = 1.5
        const val STEPS = 40
        const val START = 0.3
        const val STEP = 0.002
        const val OFF = 0.05
        const val REACH = 0.2
        const val BOUND_FEET = 30L
        const val PARAMETER_FEET = 14L
    }
}
