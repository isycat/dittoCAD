package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Weighing what a check finds of a file's loose solid costs the findings, not the solid: each finding is looked up
 * among the operands' loose edges, vertices and edge ends, never walked past them all. A loose solid has findings in
 * proportion to its edges, and walking them all for each made a check grow with their product. Counted, not timed.
 */
class ExcuseWorkTest {
    // [count] blocks side by side, each with one edge [off] both its faces: a file's loose edge, the same in each.
    private fun blocks(count: Int, off: Double): Body = Body(
        (0 until count).flatMap { index ->
            val at = Frame(Vec3(index * SPACING, 0.0, 0.0), Vec3.X, Vec3.Y)
            val block = Solids.box(Vec3(LENGTH, WIDTH, HEIGHT), "b$index", at).orThrow()
            astray(block, off)
        },
    )

    private fun astray(block: Body, off: Double): List<Face> {
        val lowest = block.edges.minBy { it.midpoint.z + it.midpoint.y }
        val line = lowest.curve as Line
        val offLine = Line(line.origin + Vec3(0.0, -off, -off), line.direction)
        val moved = Edge(offLine, lowest.start, lowest.end, lowest.startVertex, lowest.endVertex)
        val carried = { use: Coedge -> if (use.edge === lowest) Coedge(moved, use.forward) else use }
        return block.faces.map { face -> Face(face.surface, face.forward, face.loops.map { Loop(it.coedges.map(carried)) }, face.name) }
    }

    // The findings of [count] blocks whose loose edges lie a little further off than the operand's, and the lookups
    // made weighing them.
    private fun weighed(count: Int): Pair<Int, Long> {
        val operand = blocks(count, LOOSE)
        val result = blocks(count, LOOSER)
        val found = BodyCheck.findings(result)
        val before = CheckWork.excused
        assertEquals(emptyList(), BodyCheck.newFindings(result, listOf(operand), Tolerance.DEFAULT), "each is the operand's loose edge")
        return found.size to CheckWork.excused - before
    }

    @Test
    fun weighingALooseSolidsFindingsCostsTheFindings() {
        val (few, many) = listOf(FEW, MANY).map(::weighed)
        assertTrue(few.first > 0 && few.second > 0, "findings were weighed by lookup")
        assertEquals(few.first * (MANY / FEW), many.first, "findings grow with the blocks")
        assertEquals(few.second * (MANY / FEW), many.second, "things looked at weighing them grow with the findings alone")
    }

    private companion object {
        const val FEW = 4
        const val MANY = 400
        const val SPACING = 100.0
        const val LENGTH = 40.0
        const val WIDTH = 30.0
        const val HEIGHT = 20.0
        const val LOOSE = 0.03
        const val LOOSER = 0.035
    }
}
