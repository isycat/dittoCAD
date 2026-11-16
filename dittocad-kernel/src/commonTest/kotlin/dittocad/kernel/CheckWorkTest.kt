package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.area
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Kept
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How far one edge of the block lies off its faces: further than a file may be loose, so the check finds it. */
private const val ASTRAY = 0.03

/** How many steps of a drag are checked. */
private const val STEPS = 3

/**
 * A solid's own check is found once: each step of a drag checks what it made beside the solid it started from, and
 * where what it made has findings the start is checked to tell which it carried over. The start is gone over once for
 * the whole drag, not once a step. The work is counted, whatever else the machine does.
 */
class CheckWorkTest {
    /** A block one of whose edges lies [ASTRAY] off both its faces, as a file's worst may. */
    private fun astray(): Body {
        val block = Solids.box(Vec3(40.0, 30.0, 20.0), "b", Frame.WORLD).orThrow()
        val lowest = block.edges.minBy { it.midpoint.z + it.midpoint.y }
        val line = lowest.curve as Line
        val off = Line(line.origin + Vec3(0.0, -ASTRAY, -ASTRAY), line.direction)
        val moved = Edge(off, lowest.start, lowest.end, lowest.startVertex, lowest.endVertex)
        val carried = { use: Coedge -> if (use.edge === lowest) Coedge(moved, use.forward) else use }
        return Body(
            block.faces.map { face ->
                Face(face.surface, face.forward, face.loops.map { Loop(it.coedges.map(carried)) }, face.name)
            },
        )
    }

    @Test
    fun aDragChecksTheSolidItStartedFromOnce() {
        val start = astray()
        assertTrue(BodyCheck.findings(start).isNotEmpty(), "the block's stray edge is found")
        val before = CheckWork.solids
        repeat(STEPS) {
            val step = Body(start.faces)
            assertEquals(emptyList(), BodyCheck.newFindings(step, listOf(start), Tolerance.DEFAULT), "what the step carried over")
        }
        assertEquals(STEPS.toLong(), CheckWork.solids - before, "solids gone over in $STEPS steps")
    }

    /**
     * What each edge adds to a face's area is kept with the edge and given again to a face on the same surface that
     * holds it, whichever of its corners that face integrates from: the cones beside a face of Wabeco's F57, of 119
     * edges each, 116 of them left alone, were summed whole at every step of a drag, since the corner they are
     * integrated from was one the move shifted. Here each rounded corner of a drafted block, a cone, is held again with
     * its outline begun at the corner across from where it began: every edge is given again, and the area is the same.
     * A flat face keeps its whole outline's area already.
     */
    @Test
    fun aFaceBegunAtAnotherCornerSumsNoEdgeAgain() {
        val sides = (0..3).map { FaceName("box.side$it") }.toSet()
        val block = box(40.0, 30.0, 20.0)
        val upright = (0..3).flatMap { Blends.edgesBetween(block, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }
        val rounded = Blends.fillet(block, upright, CORNER, "f").orThrow()
        val walls = rounded.faces.map { it.name }.filter { it in sides || it.value.startsWith("f") }.toSet()
        val drafted = Shells.draft(rounded, walls, PI / 180, Frame.WORLD).orThrow()
        drafted.faces.filter { it.surface is Cone }.forEach { face ->
            val area = face.area()
            val outline = face.loops.single().coedges
            val begun = Face(face.surface, face.forward, listOf(Loop(outline.drop(2) + outline.take(2))), face.name)
            val before = Kept.given
            assertNear(area, begun.area(), relative = 1e-12, what = "${face.name} begun across from where it began")
            assertEquals(outline.size.toLong(), Kept.given - before, "edges of ${face.name} given again")
        }
    }
}

/** A drafted block's rounded corners. */
private const val CORNER = 5.0
