package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A block whose upright edge is rounded, a step cut into the round's foot by a flat face that runs along it, and the
 * edge where that face cut the round rounded smaller: the small fillet runs smoothly into the round along its length,
 * part way round its arc, as a file's fillet laid on a round does (the reference door-stop STEP fixture, its wall face 10 beside
 * round 11). It rides on the round and is no side of it: a wall the round runs into moved, the round is made anew
 * between its two walls and the small fillet after it, on it.
 */
class RoundUnderAFilletMoveTest {
    @Test
    fun aWallMovedMakesTheRoundAnewAndTheFilletLaidOnIt() {
        val body = stepped(DEEP)
        val wall = body.faces.single { it.surface is Plane && it.edges.all { edge -> abs(edge.midpoint.y - DEEP) < 1e-9 } }.name
        listOf(0.5, -0.5, 2.0, 0.005).forEach { distance ->
            val moved = Shells.moveFace(body, wall, distance).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "the wall moved $distance: the check")
            assertEquals(body.faces.size, moved.faces.size, "the wall moved $distance: its faces")
            val afresh = stepped(DEEP + distance).properties.volume
            assertNear(afresh, moved.properties.volume, 1e-9, "the wall moved $distance, beside one made so:")
        }
    }

    /** The block [deep] from front to back, its far upright edge rounded [ROUND], stepped at its foot and that edge rounded [SMALL]. */
    private fun stepped(deep: Double): Body {
        val block = box(WIDE, deep, HIGH)
        val upright = { edge: Edge -> edge.curve is Line && listOf(edge.startVertex, edge.endVertex).all { at(it.position, WIDE, deep) } }
        val rounded = Blends.fillet(block, block.edges.filter(upright), ROUND, "round").orThrow()
        val step = box(WIDE, DEEP, STEP + 1.0, Vec3(CUT, STEP_FROM, -1.0), "step")
        val cut = Booleans.subtract(rounded, step).orThrow()
        val onRound = cut.edges.filter { edge ->
            edge.curve is Line && abs(edge.startVertex.position.x - CUT) < 1e-9 && abs(edge.endVertex.position.x - CUT) < 1e-9 &&
                cut.faces.any { it.surface is Cylinder && edge in it.edges }
        }
        return Blends.fillet(cut, onRound, SMALL, "small").orThrow()
    }

    private fun at(p: Vec3, x: Double, y: Double): Boolean = abs(p.x - x) < 1e-9 && abs(p.y - y) < 1e-9

    private companion object {
        const val WIDE = 40.0
        const val DEEP = 30.0
        const val HIGH = 20.0
        const val ROUND = 4.0
        const val SMALL = 0.5
        const val STEP = 8.0

        // Where along the block's depth the step begins.
        const val STEP_FROM = 20.0

        // Where the step's flat face stands: part way round the round's arc.
        const val CUT = 38.0
    }
}
