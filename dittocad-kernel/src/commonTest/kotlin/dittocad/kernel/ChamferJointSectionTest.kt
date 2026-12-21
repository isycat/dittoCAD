package dittocad.kernel

import dittocad.kernel.blend.ChamferAsk
import dittocad.kernel.blend.Section
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Two picked edges a file splits one smooth edge into, meeting a little apart in direction (Rugótorony's rims, three
 * edges between the same two faces, 0.0003 rad apart where they meet): both their chamfers' wedges end on one section
 * there, square to the way they run on, so the two cuts meet along one line and leave no vertex a micron off its
 * curves. At a corner each wedge ends on its own section.
 */
class ChamferJointSectionTest {
    private val plate = Solids.extrude(
        Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(LONG, 0.0), Vec2(2 * LONG, KINK * LONG), Vec2(2 * LONG, LONG), Vec2(0.0, LONG))),
        Frame.WORLD,
        THICK,
        "p",
    ).orThrow()

    private fun topAt(x: Double, y: Double): List<Edge> = plate.edges.filter { edge ->
        listOf(edge.startVertex, edge.endVertex).any { it.position == Vec3(x, y, THICK) } &&
            edge.startVertex.position.z == THICK && edge.endVertex.position.z == THICK
    }

    @Test
    fun edgesRunningOnIntoEachOtherShareTheSectionTheirWedgesEndOn() {
        val picked = topAt(LONG, 0.0)
        val joint = picked.first().let { if (it.startVertex.position == Vec3(LONG, 0.0, THICK)) it.startVertex else it.endVertex }
        val across = assertNotNull(ChamferAsk(plate, picked, setOf(joint), Section.Flat(DISTANCE), "c", Tolerance.DEFAULT).across(joint))
        // Halving the turn: the way the two run on, tilted half the kink.
        val halfway = Vec2(1.0, KINK / 2).let { Vec3(it.x, it.y, 0.0).normalized() }
        assertNear(1.0, kotlin.math.abs(across dot halfway), 1e-15, "square to the way they run")
    }

    @Test
    fun edgesMeetingAtACornerEndOnTheirOwnSections() {
        val picked = topAt(2 * LONG, KINK * LONG)
        val corner = picked.first().let {
            if (it.startVertex.position == Vec3(2 * LONG, KINK * LONG, THICK)) it.startVertex else it.endVertex
        }
        assertNull(ChamferAsk(plate, picked, setOf(corner), Section.Flat(DISTANCE), "c", Tolerance.DEFAULT).across(corner))
    }

    private companion object {
        const val LONG = 10.0
        const val THICK = 2.0
        const val DISTANCE = 0.5
        const val KINK = 1e-8
    }
}
