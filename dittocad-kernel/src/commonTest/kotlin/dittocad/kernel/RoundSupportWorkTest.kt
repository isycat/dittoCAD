package dittocad.kernel

import dittocad.kernel.construct.EdgeWalkWork
import dittocad.kernel.construct.EdgeWalks
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.VanishingFaces
import dittocad.kernel.construct.VanishingWork
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.numbers.Message
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Counted 10 vs 1,000 unrelated-solids scale invariance and parity tests for construct support hot paths:
 * `EdgeWalks` and `VanishingFaces`.
 */
class RoundSupportWorkTest {
    private fun boxAt(x: Double, y: Double, z: Double, tag: String): Body =
        Solids.box(Vec3(4.0, 4.0, 4.0), tag, Frame(Vec3(x, y, z), Vec3.X, Vec3.Y)).orThrow()

    private fun withUnrelatedBoxes(body: Body, count: Int, z: Double = -20.0): Body {
        val extras = (0 until count).map { i -> boxAt(100.0 + i * 6.0, 0.0, z, "u$i") }
        return Body(body.faces + extras.flatMap { it.faces })
    }

    @Test
    fun edgeWalksScaleIndependentlyOfUnrelatedSolids() {
        val target = boxAt(0.0, 0.0, 0.0, "box")
        val targetEdge = target.edges.first()
        val start = targetEdge.startVertex
        val end = targetEdge.endVertex

        fun measuredWalk(unrelated: Int): Pair<Int, Long> {
            val body = withUnrelatedBoxes(target, unrelated)
            val before = EdgeWalkWork.verticesRead
            val walks = EdgeWalks(body) { true }
            assertTrue(walks.joined(start, end))
            val runs = walks.runs(start, setOf(end), 2)
            val vertices = EdgeWalkWork.verticesRead - before
            return runs.size to vertices
        }

        val (smallRuns, smallVerts) = measuredWalk(10)
        val (largeRuns, largeVerts) = measuredWalk(1_000)
        assertEquals(smallRuns, largeRuns)
        assertEquals(smallVerts, largeVerts, "EdgeWalks must read only visited vertices via body.facesAt")
        assertTrue(smallVerts <= 8L, "expected local vertex reads only, got $smallVerts")
    }

    @Test
    fun vanishingFacesCornerAndBoundsScaleIndependentlyOfUnrelatedSolids() {
        val target = Solids.box(Vec3(10.0, 10.0, 10.0), "box", Frame.WORLD).orThrow()
        val topFace = target.faces.single { face ->
            val p = face.surface as? Plane ?: return@single false
            face.normalAt(p.frame.origin).z > 0.99
        }
        val vanishing = VanishingFaces(0.5, Tolerance.DEFAULT)
        val cornerFailure = Failure(FailureKind.UNSUPPORTED_GEOMETRY, Message.of("unmet"), listOf(Vec3(0.0, 0.0, 10.0)))

        fun measuredCorner(unrelated: Int): Pair<Int, Long> {
            val body = withUnrelatedBoxes(target, unrelated)
            val before = VanishingWork.cornerFacesChecked
            val faces = vanishing.atCorners(body, cornerFailure)
            return faces.size to (VanishingWork.cornerFacesChecked - before)
        }

        val (smallCornerCount, smallCornerWork) = measuredCorner(10)
        val (largeCornerCount, largeCornerWork) = measuredCorner(1_000)
        assertEquals(3, smallCornerCount)
        assertEquals(smallCornerCount, largeCornerCount)
        assertEquals(smallCornerWork, largeCornerWork, "atCorners must query facesMeeting in O(log F + k)")

        val innerCore = Solids.box(Vec3(8.0, 8.0, 9.0), "inner", Frame(Vec3(1.0, 1.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        fun measuredBounds(unrelated: Int): Pair<Boolean, Long> {
            val hollow = withUnrelatedBoxes(innerCore, unrelated, z = -20.0)
            val before = VanishingWork.edgesChecked
            val ok = vanishing.bounds(topFace, hollow)
            return ok to (VanishingWork.edgesChecked - before)
        }

        val (smallOk, smallEdgeWork) = measuredBounds(10)
        val (largeOk, largeEdgeWork) = measuredBounds(1_000)
        assertTrue(smallOk)
        assertTrue(largeOk)
        assertEquals(0L, smallEdgeWork, "hollow wholly on inner side must prune all edges via edgesWhere")
        assertEquals(0L, largeEdgeWork)

        val poking = Solids.box(Vec3(8.0, 8.0, 9.8), "poke", Frame(Vec3(1.0, 1.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        assertFalse(vanishing.bounds(topFace, poking), "box poking past moved plane must return false")
    }
}
