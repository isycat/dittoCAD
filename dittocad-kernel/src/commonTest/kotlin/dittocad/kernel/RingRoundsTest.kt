package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.RingRounds
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Fillets taken off where the surfaces of their two sides meet again: round a boss's foot, and along a box's edge. */
class RingRoundsTest {
    @Test
    fun aRingRoundABossFootClosesOnTheCircleWhereBossAndPlateMeet() {
        val plate = Solids.box(Vec3(40.0, 40.0, 5.0), "b", Frame(Vec3(-20.0, -20.0, -5.0), Vec3.X, Vec3.Y)).orThrow()
        val boss = Solids.cylinder(BOSS, 10.0, "a", Frame.WORLD).orThrow()
        val sharp = Booleans.union(plate, boss).orThrow()
        val foot = sharp.edges.single { edge ->
            edge.midpoint.z < 1.0 && sharp.faces.any { edge in it.edges && (it.surface as? Cylinder)?.radius == BOSS }
        }
        assertTakenOff(sharp, Blends.fillet(sharp, listOf(foot), RADIUS, "f").orThrow())
    }

    @Test
    fun aRunAlongABoxEdgeEndsAtCornersWhereItsSidesMeetTheEndFaces() {
        val box = Solids.box(Vec3(20.0, 10.0, 6.0), "b").orThrow()
        val edge = box.edges.single { it.midpoint.distanceTo(Vec3(10.0, 10.0, 6.0)) < 1e-9 }
        assertTakenOff(box, Blends.fillet(box, listOf(edge), RADIUS, "f").orThrow())
    }

    @Test
    fun threeRunsMeetingAtABoxCornerCloseOnTheCornerTheirSidesMeetAt() {
        val box = Solids.box(Vec3(20.0, 10.0, 6.0), "b").orThrow()
        val corner = Vec3(20.0, 10.0, 6.0)
        val edges = box.edges.filter { it.startVertex.position == corner || it.endVertex.position == corner }
        assertTakenOff(box, Blends.fillet(box, edges, RADIUS, "f").orThrow())
    }

    @Test
    fun aRunEndingOnAnotherRunClosesWhereItsSidesMeetTheFaceBeyond() {
        val box = Solids.box(Vec3(20.0, 10.0, 6.0), "b").orThrow()
        val top = box.edges.single { it.midpoint.distanceTo(Vec3(10.0, 10.0, 6.0)) < 1e-9 }
        val end = box.edges.single { it.midpoint.distanceTo(Vec3(20.0, 5.0, 6.0)) < 1e-9 }
        assertTakenOff(box, Blends.fillet(box, listOf(top, end), RADIUS, "f").orThrow())
    }

    private fun assertTakenOff(sharp: Body, filleted: Body) {
        val fillets = filleted.faces.map { it.name }.filter { it.value.startsWith("f[") }.toSet()
        val rounds = fillets.mapNotNull { Rounds.roundOf(filleted, it, Tolerance.DEFAULT) }
        val taken = assertNotNull(RingRounds.removed(filleted, fillets, rounds, Tolerance.DEFAULT), "taken off")
        assertEquals(emptyList(), BodyCheck.findings(taken).map { it.message }, "the check")
        assertNear(sharp.properties.volume, taken.properties.volume, 1e-9, "the volume of the body never rounded:")
        assertEquals(sharp.faces.size, taken.faces.size, "its faces")
    }

    private companion object {
        const val BOSS = 10.0
        const val RADIUS = 1.0
    }
}
