package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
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

    /** A cylinder's top filleted by its own radius is a dome: a hemisphere on what is left of the cylinder. */
    @Test
    fun aCylindersTopFilletedByItsRadiusIsADome() {
        val post = cylinder(5.0, 10.0)
        val dome = Blends.fillet(post, post.edges.filter { abs(it.midpoint.z - 10.0) < 1e-6 }, 5.0, "dome").orThrow()
        assertNear(PI * 25.0 * 5.0 + 2.0 / 3.0 * PI * 125.0, checkedProperties(dome).volume, what = "a dome on a 5 mm post:")
    }

    /**
     * An obround boss's top filleted by its ends' radius, as wide as half the boss: each end's half turn is a quarter of
     * a ball, each straight side a quarter of a cylinder, and the top is rounded right across.
     */
    @Test
    fun anObroundBossFilletedByItsEndsRadiusIsRoundedRightAcross() {
        val ends = listOf(10.0, 30.0).map { x -> cylinder(END, 10.0, Frame.WORLD.copy(origin = Vec3(x, 15.0, 20.0))) }
        val boss = ends.fold(box(20.0, 2 * END, 10.0, at = Vec3(10.0, 15.0 - END, 20.0))) { made, end ->
            Booleans.union(made, end).orThrow()
        }
        val bossed = Booleans.union(box(40.0, 30.0, 20.0), boss).orThrow()
        val top = bossed.edges.filter { edge -> listOf(edge.midpoint, edge.startVertex.position).all { abs(it.z - 30.0) < 1e-6 } }
        val rounded = Blends.fillet(bossed, top, END, "top").orThrow()
        val squareCorner = END * END * (1.0 - PI / 4.0)
        val removed = 2 * squareCorner * 20.0 + 2 * (PI * END * END * END / 2.0 - PI * END * END * END / 3.0)
        assertNear(
            24000.0 + 20.0 * 2 * END * 10.0 + PI * END * END * 10.0 - removed,
            checkedProperties(rounded).volume,
            what = "the obround boss:",
        )
    }

    /** The volume at the uprights' size against the line through two sizes just under it, on which it lies to rounding. */
    private fun assertSmooth(blend: (Double) -> Body) {
        val (under, nearer, at) = listOf(UPRIGHT - 2 * STEP, UPRIGHT - STEP, UPRIGHT).map { checkedProperties(blend(it)).volume }
        assertNear(2 * nearer - under, at, what = "the volume left at the uprights' own size:")
    }

    private companion object {
        const val HOLE = 4.0
        const val UPRIGHT = 2.0
        const val STEP = 1e-4
        const val END = 4.0
    }
}
