package dittocad.kernel

import dittocad.kernel.construct.Arranged
import dittocad.kernel.construct.MoveSupports
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.AS_WRITTEN
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UnlinkedRimTest {
    private val top = FaceName("block.top")
    private val block = Solids.box(Vec3(2.0, 3.0, 4.0), "block").orThrow()

    private fun withSplineRim(): Body {
        val wall = block.facesBeside(assertNotNull(block.faceCalled(top))).first()
        val rim = wall.edges.associateWith { edge ->
            val ends = listOf(edge.startVertex.position, edge.endVertex.position)
            val curve = BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), ends)
            Edge(curve, 0.0, 1.0, edge.startVertex, edge.endVertex)
        }
        return Body(
            block.faces.map { face ->
                val loops = face.loops.map { loop ->
                    Loop(loop.coedges.map { use -> rim[use.edge]?.let { Coedge(it, use.forward) } ?: use })
                }
                Face(face.surface, face.forward, loops, face.name)
            },
        )
    }

    @Test
    fun thePullStillMovesTheTopWhenTheArrangementCannotJoinItsWalls() {
        val pulled = Shells.shiftFace(withSplineRim(), top, Vec3.Z * 0.5).orThrow()
        val expected = Shells.shiftFace(block, top, Vec3.Z * 0.5).orThrow()
        assertEquals(checkedProperties(expected).volume, checkedProperties(pulled).volume, Tolerance.DEFAULT.linear)
        assertEquals(expected.faces.map { it.name }.toSet(), pulled.faces.map { it.name }.toSet())
    }

    @Test
    fun anImportedRimUsesTheGapsAtItsEdges() {
        val fit = Tolerance.DEFAULT.copy(beside = AS_WRITTEN)
        val body = withSplineRim()
        val face = assertNotNull(body.faceCalled(top))
        assertTrue(MoveSupports(body, face, 0.5, fit).leavesOpenRim())
        assertFalse(MoveSupports(body, face, -0.5, fit).leavesOpenRim())
        assertFalse(MoveSupports(block, assertNotNull(block.faceCalled(top)), 0.5, fit).leavesOpenRim())
    }

    @Test
    fun onlyTheRimBesideThePickedFaceIsMeasured() {
        fun work(count: Int): Long {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3.X * (it + 2.0) * 2.0, "box$it") }
            val body = Body(withSplineRim().faces + others.flatMap { it.faces })
            val before = MoveWork.rimEdges
            assertNull(Arranged.movedOrNull(body, top, 0.5, Tolerance.DEFAULT))
            return MoveWork.rimEdges - before
        }
        assertEquals(4L, work(10))
        assertEquals(4L, work(1_000))
    }
}
