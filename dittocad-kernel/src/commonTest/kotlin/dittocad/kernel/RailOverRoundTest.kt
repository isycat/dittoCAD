package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A block whose front foot is rounded, a plate laid over it, and a rail under the plate joined on after the round,
 * reaching into the block's front lower than the round's top (the nozzle base's rails): the round is resized under
 * the rail, which stays as it was joined, and the face moves so.
 */
class RailOverRoundTest {
    /** The block rounded at [radius], the plate and the rail joined on after. */
    private fun railed(radius: Double): Body {
        val block = box(40.0, 14.0, 5.0, Vec3(-20.0, 0.0, 0.0), "block")
        val foot = Blends.edgesBetween(block, FaceName("block.front"), FaceName("block.bottom")).ifEmpty {
            block.edges.filter { edge -> listOf(edge.startVertex, edge.endVertex).all { it.position.y == 0.0 && it.position.z == 0.0 } }
        }
        val rounded = Blends.fillet(block, foot, radius, "foot").orThrow()
        val plate = box(40.0, 20.0, 3.0, Vec3(-20.0, -6.0, 5.0), "plate")
        val rail = cylinder(RAIL, 9.0, Frame(Vec3(0.0, -6.0, 5.0), Vec3.Z, Vec3.X), "rail")
        return listOf(plate, rail).fold(rounded) { made, joined -> Booleans.union(made, joined).orThrow() }
    }

    private fun Body.volume() = checkedProperties(this).volume

    @Test
    fun theRoundIsResizedUnderTheRail() {
        val body = railed(4.0)
        val round = Rounds.of(body).single()
        listOf(3.5, 4.5).forEach { radius ->
            val resized = Rounds.resize(body, setOf(round.face), radius).orThrow()
            assertNear(railed(radius).volume(), resized.volume(), 1e-9, "at $radius")
            val named = { made: Body -> made.faces.map { it.name }.toSet() }
            assertEquals(named(body), named(resized), "every face named as it was, at $radius")
        }
    }

    @Test
    fun theRoundMovesUnderTheRail() {
        val body = railed(4.0)
        val round = Rounds.of(body).single()
        listOf(0.05, -0.05).forEach { by ->
            val moved = Shells.moveFace(body, round.face, by).orThrow()
            assertNear(railed(round.radiusMovedBy(by)).volume(), moved.volume(), 1e-9, "moved $by")
        }
    }

    private companion object {
        const val RAIL = 2.2
    }
}
