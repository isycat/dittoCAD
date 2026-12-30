package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.Finding
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ColdEdgeUsesTest {
    private fun boxes(count: Int) = Body(
        (0 until count).flatMap { index ->
            val at = Frame(Vec3.X * (2.0 * index), Vec3.X, Vec3.Y)
            Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", at).orThrow().faces
        },
    )

    private fun Body.top() = assertNotNull(faceCalled(FaceName("box0.top")))

    private fun Body.changeTop(replacement: List<Face>) = carriedBody(this, mapOf(top() to replacement), emptyList())

    private fun checked(stock: Body, result: Body): List<Finding> {
        val cold = BodyCheck.newFindings(result, listOf(stock), Tolerance.DEFAULT)
        assertFalse(result.usesOfHeld.isInitialized())
        result.usesOf
        val warm = BodyCheck.newFindings(result, listOf(stock), Tolerance.DEFAULT)
        fun details(found: List<Finding>) = found.map { Triple(it.message, it.faces, it.at) }
        assertEquals(details(warm), details(cold))
        return cold
    }

    @Test
    fun aSeamHasBothUsesOnTheSameFace() {
        val stock = Body(Solids.cylinder(1.0, 2.0, "round").orThrow().faces)
        val wall = stock.faces.single { it.surface is Cylinder }
        val (low, high) = wall.loops.map { it.coedges.single() }
        val foot = low.startVertex
        val head = high.startVertex
        val line = Line(foot.position, Vec3.Z)
        val seam = Edge(line, 0.0, foot.position.distanceTo(head.position), foot, head)
        val loop = Loop(listOf(low, Coedge(seam, true), high, Coedge(seam, false)))
        val result = carriedBody(stock, mapOf(wall to listOf(wall.withLoops(listOf(loop)))), emptyList())
        assertTrue(checked(stock, result).isEmpty())
        assertTrue(result.answers.paired)
        assertTrue(BodyCheck.findings(Body(result.faces)).isEmpty())
    }

    @Test
    fun aLocalCheckReadsTheSameBoundariesWithMoreDistantBoxes() {
        fun counted(count: Int): Pair<Long, Long> {
            val stock = boxes(count)
            val top = stock.top()
            val uses = top.loops.single().coedges
            val rotated = top.withLoops(listOf(Loop(uses.drop(1) + uses.first())))
            val result = stock.changeTop(listOf(rotated))
            val faces = FaceReads.faces
            val boundaries = CheckWork.boundaryReads
            assertTrue(BodyCheck.newFindings(result, listOf(stock), Tolerance.DEFAULT).isEmpty())
            val reads = FaceReads.faces - faces to CheckWork.boundaryReads - boundaries
            assertEquals(uses.size.toLong(), reads.second)
            assertFalse(result.answers.paired)
            assertFalse(result.usesOfHeld.isInitialized())
            return reads
        }
        assertEquals(counted(10), counted(1_000))
    }

    @Test
    fun theLocalCheckReportsMissingReversedAndRepeatedUsesInTheSameOrderAsAFullCheck() {
        fun compare(message: String, replacement: (Face) -> List<Face>) {
            val stock = boxes(1)
            val result = stock.changeTop(replacement(stock.top()))
            val local = checked(stock, result)
            val full = BodyCheck.findings(Body(result.faces))
            fun defects(found: List<Finding>) = found.filter { message in it.message }.map { it.faces to it.at }
            val expected = defects(full)
            assertTrue(expected.isNotEmpty())
            assertEquals(expected, defects(local))
        }
        compare("1 uses") { emptyList() }
        compare("twice in one direction") { top ->
            listOf(Face(top.surface, !top.forward, top.loops.map(Loop::reversed), top.name))
        }
        compare("4 uses") { top ->
            val uses = top.loops.single().coedges
            val first = uses.first()
            listOf(top.withLoops(listOf(Loop(listOf(first, first.reversed()) + uses))))
        }
    }
}
