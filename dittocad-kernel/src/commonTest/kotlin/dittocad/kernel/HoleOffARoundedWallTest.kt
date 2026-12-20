package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A slot's wall rounded into its floor, and a round hole sunk through the floor whose wall just touches the slot's wall:
 * at the corner where the round meets the wall, the hole's wall touches both, and the round lies in two pieces either
 * side of it (a pocket's corner in the reference Wabeco assembly, drafted there). Moved off the wall, the hole's wall crosses
 * the round below the corner and the pieces join: the corner splits along a seam across the round. Each move comes out
 * as the body built with the hole that much smaller.
 */
class HoleOffARoundedWallTest {
    @Test
    fun theHoleMovedOffTheWallLeavesTheRoundWhole() {
        for (by in listOf(0.01, 0.05, 0.4)) {
            val body = built()
            val hole = body.faces.single { face -> (face.surface as? Cylinder)?.let { abs(it.radius - HOLE) < 1e-9 } == true }
            val moved = Shells.moveFace(body, hole.name, by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "moved $by: the check")
            assertNear(built(HOLE - by).properties.volume, moved.properties.volume, 1e-9, "moved $by, beside one built so:")
        }
    }

    /** The block with the slot, its wall rounded, and the hole of [radius] about the line [HOLE] from the wall. */
    private fun built(radius: Double = HOLE): Body {
        val block = Solids.box(Vec3(20.0, 40.0, 10.0), "a", Frame.WORLD.copy(origin = Vec3(-10.0, -20.0, -10.0))).orThrow()
        val slot = Solids.box(Vec3(8.0, 60.0, 1.0 - FLOOR), "s", Frame.WORLD.copy(origin = Vec3(0.0, -30.0, FLOOR))).orThrow()
        val cut = Booleans.subtract(block, slot).orThrow()
        val atFoot = { at: Vec3 -> abs(at.x) < 1e-9 && abs(at.z - FLOOR) < 1e-9 }
        val foot = cut.edges.single { edge -> edge.curve is Line && atFoot(edge.startVertex.position) && atFoot(edge.endVertex.position) }
        val rounded = Blends.fillet(cut, listOf(foot), ROUND, "r").orThrow()
        val hole = Solids.cylinder(radius, 8.0, "h", Frame.WORLD.copy(origin = Vec3(HOLE, 0.0, -7.0))).orThrow()
        return Booleans.subtract(rounded, hole).orThrow()
    }

    private companion object {
        const val FLOOR = -4.0
        const val ROUND = 2.0
        const val HOLE = 3.0
    }
}
