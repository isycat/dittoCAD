package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test

/**
 * A block with a hole cut half into one side, the hole's two upright edges filleted, then the top's whole rim blended
 * at the uprights' own size (smoke-model, 2026-11-18, both at the 2 mm default): round each rounded upright the blend
 * is as wide as the upright's radius, so it touches the top at one point on the upright's axis, a ball for a fillet and
 * a cone's apex for a chamfer. It was refused as running past the edges beside it. What it takes runs on smoothly from
 * the sizes just under the uprights', where the blend touches the top in a short arc.
 */
class ApexRimBlendTest {
    private val holed: Body = Booleans.subtract(
        box(40.0, 40.0, 20.0, at = Vec3(70.0, 0.0, 0.0)),
        cylinder(HOLE, 40.0, Frame.WORLD.copy(origin = Vec3(70.0, 20.0, -10.0))),
    ).orThrow()
    private val rounded: Body = Blends.fillet(
        holed,
        holed.edges.filter { edge -> edge.midpoint.let { abs(it.z - 10.0) + abs(it.x - 70.0) + abs(abs(it.y - 20.0) - HOLE) < 1e-6 } },
        UPRIGHT,
        "upright",
    ).orThrow()
    private val rim = rounded.edges.filter { abs(it.midpoint.z - 20.0) < 1e-6 }

    @Test
    fun aFilletAsWideAsTheRoundedUprightsBallsRoundThem() = assertSmooth { Blends.fillet(rounded, rim, it, "top").orThrow() }

    @Test
    fun aChamferAsWideAsTheRoundedUprightsComesToAnApexOverThem() = assertSmooth { Blends.chamfer(rounded, rim, it, "top").orThrow() }

    /** The volume at the uprights' size against the line through two sizes just under it, on which it lies to rounding. */
    private fun assertSmooth(blend: (Double) -> Body) {
        val (under, nearer, at) = listOf(UPRIGHT - 2 * STEP, UPRIGHT - STEP, UPRIGHT).map { checkedProperties(blend(it)).volume }
        assertNear(2 * nearer - under, at, what = "the volume left at the uprights' own size:")
    }

    private companion object {
        const val HOLE = 4.0
        const val UPRIGHT = 2.0
        const val STEP = 1e-4
    }
}
