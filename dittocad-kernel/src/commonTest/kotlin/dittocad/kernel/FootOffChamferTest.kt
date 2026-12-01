package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test

/**
 * A boss standing out of a block's side, its underside just where the chamfer along the block's bottom edge meets the
 * side: the boss's underside meets the chamfer along the line where the chamfer runs into the side, so the side's plane
 * passes along that edge too, as a drive dog's pin (KB-34) meets the round under it on the line where the round runs
 * into the rim. Raised, the underside leaves that edge to the chamfer and the side, which go on meeting along it, and
 * the side fills in under the boss. It was met by the chamfer run on past the side instead, a sliver standing out of it.
 */
class FootOffChamferTest {
    /** A prism of [outline] in the xz plane, from y = -[from] back to y = -[to]. */
    private fun prism(outline: List<Vec2>, from: Double, to: Double, name: String): Body =
        Solids.extrude(Profile.polygon(outline), Frame(Vec3(0.0, -from, 0.0), Vec3.X, Vec3.Z), to - from, name).orThrow()

    private val block =
        prism(listOf(Vec2(CHAMFER, 0.0), Vec2(2.0, 0.0), Vec2(2.0, 1.0), Vec2(0.0, 1.0), Vec2(0.0, CHAMFER)), 0.0, 2.0, "block")

    private fun boss(bottom: Double): Body =
        prism(listOf(Vec2(-1.0, bottom), Vec2(0.0, bottom), Vec2(0.0, TOP), Vec2(-1.0, TOP)), NEAR, FAR, "boss")

    @Test
    fun aBossRaisedOffTheLineWhereAChamferMeetsTheSideLeavesTheSideUnderIt() {
        val body = Booleans.union(block, boss(CHAMFER)).orThrow()
        val underside = body.faces.single { face ->
            face.edges.all { e -> abs(e.startVertex.position.z - CHAMFER) < 1e-9 } && face.edges.any { e -> e.startVertex.position.x < 0.0 }
        }.name
        listOf(0.01, 0.2).forEach { by ->
            val expected = Booleans.union(block, boss(CHAMFER + by)).orThrow()
            val moved = Shells.moveFace(body, underside, -by).orThrow()
            assertNear(MassProperties.of(expected).volume, checkedProperties(moved).volume, 1e-9, "raised $by:")
        }
    }

    private companion object {
        const val CHAMFER = 0.3
        const val TOP = 0.8
        const val NEAR = 0.5
        const val FAR = 1.5
    }
}
