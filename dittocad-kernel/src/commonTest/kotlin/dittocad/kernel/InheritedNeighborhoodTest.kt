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
import dittocad.kernel.topology.carriedBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InheritedNeighborhoodTest {
    private fun block(gap: Double): Body {
        val box = Solids.box(Vec3(40.0, 30.0, 20.0), "stock").orThrow()
        val edge = box.edges.minBy { it.midpoint.z + it.midpoint.y }
        val line = edge.curve as Line
        val shifted = Line(line.origin + Vec3(0.0, -gap, -gap), line.direction)
        val moved = Edge(shifted, edge.start, edge.end, edge.startVertex, edge.endVertex)
        val replace = { use: Coedge -> if (use.edge === edge) Coedge(moved, use.forward) else use }
        return Body(
            box.faces.map { face ->
                Face(face.surface, face.forward, face.loops.map { Loop(it.coedges.map(replace)) }, face.name)
            },
        )
    }

    private fun operand(count: Int): Body {
        val others = (1..count).flatMap {
            val at = Frame(Vec3(100.0 + it * 2.0, 0.0, 0.0), Vec3.X, Vec3.Y)
            Solids.box(Vec3(1.0, 1.0, 1.0), "box$it", at).orThrow().faces
        }
        return carriedBody(Body(others), emptyMap(), block(GAP).faces)
    }

    @Test
    fun inheritingAnEdgeGapChecksNoDistantLoopsOrLids() {
        fun work(count: Int): Pair<Long, Long> {
            val old = operand(count)
            val result = block(GAP)
            assertTrue(BodyCheck.findings(result).isNotEmpty())
            val reads = CheckWork.boundaryReads
            val folds = CheckWork.folds
            val left = BodyCheck.newFindings(result, listOf(old), Tolerance.DEFAULT)
            assertEquals(emptyList(), left)
            return (CheckWork.boundaryReads - reads) to (CheckWork.folds - folds)
        }
        val small = work(10)
        assertTrue(small.first > 0 && small.second > 0)
        assertEquals(small, work(1000))
    }

    @Test
    fun changingToleranceDoesNotExcuseANewGap() {
        val old = operand(1)
        val flat = Body(old.faces.toList())
        val result = block(GAP * 4.0)
        val relaxed = Tolerance(linear = GAP * 6.0)
        for (fit in listOf(Tolerance.DEFAULT, relaxed, Tolerance.DEFAULT)) {
            val expected = BodyCheck.newFindings(result, listOf(flat), fit)
            val found = BodyCheck.newFindings(result, listOf(old), fit)
            assertEquals(fit == relaxed, expected.isEmpty())
            assertEquals(expected, found)
        }
    }

    private companion object {
        const val GAP = 0.03
    }
}
