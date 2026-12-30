package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Counted scale checks for systemic topology lookups on carried RunFaces bodies: edgesEnding, edgesAt,
 * usesOf, and bounds/bounded summaries on Runs.
 */
class TopologySystemicScaleWorkTest {
    @Test
    fun edgesEndingReadsZeroRunFacesAndMatchesBodyEdgeOrderAcrossTenAndThousandSolids() {
        val sharp = box(20.0, 20.0, 10.0)
        val upright = sharp.edges.first { it.curve is Line && abs(it.startVertex.position.z - it.endVertex.position.z) > 1e-6 }
        val rounded = Blends.fillet(sharp, listOf(upright), 3.0, "u").orThrow()
        val sampleVertices = rounded.vertices
        for (unrelated in listOf(10, 1_000)) {
            val carried = withUnrelatedBoxes(rounded, unrelated)
            val fresh = Body(carried.faces.toList())
            FaceReads.faces = 0L
            for (vertex in sampleVertices) {
                assertEquals(fresh.edgesAt[vertex].orEmpty(), carried.edgesEnding(vertex), "edgesEnding order ($unrelated)")
            }
            assertEquals(0L, FaceReads.faces, "edgesEnding must read zero RunFaces on $unrelated unrelated solids")
        }
    }

    @Test
    fun edgesAtReadsZeroRunFacesAndMatchesExactOrder() {
        val drum = cylinder(8.0, 12.0, Frame.WORLD, "drum")
        val sampleVertices = drum.vertices
        for (unrelated in listOf(10, 1_000)) {
            val carried = withUnrelatedBoxes(drum, unrelated)
            val fresh = Body(carried.faces.toList())
            FaceReads.faces = 0L
            assertEquals(fresh.edgesAt.size, carried.edgesAt.size)
            for (vertex in sampleVertices) {
                assertEquals(fresh.edgesAt[vertex], carried.edgesAt[vertex], "edgesAt match ($unrelated)")
            }
            assertEquals(0L, FaceReads.faces, "edgesAt must read zero RunFaces on $unrelated unrelated solids")
        }
    }

    @Test
    fun usesOfOnUncarriedRunFacesReadsZeroRunFacesAndMatchesFreshUses() {
        val base = box(20.0, 20.0, 10.0)
        val sampleEdges = base.edges
        for (unrelated in listOf(10, 1_000)) {
            val carried = withUnrelatedBoxes(base, unrelated)
            val fresh = Body(carried.faces.toList())
            assertFalse(carried.usesOfHeld.isInitialized(), "precondition: usesOfHeld not warmed ($unrelated)")
            FaceReads.faces = 0L
            val uses = carried.usesOf
            assertEquals(fresh.usesOf.size, uses.size)
            for (edge in sampleEdges) {
                assertTrue(edge in uses, "edge must be present in usesOf ($unrelated)")
                assertEquals(fresh.usesOf[edge], uses[edge], "usesOf match ($unrelated)")
            }
            assertEquals(0L, FaceReads.faces, "usesOf must read zero RunFaces on $unrelated unrelated solids")
            assertFalse(carried.usesOfHeld.isInitialized(), "EdgeUsesMap must leave usesOfHeld uninitialized ($unrelated)")
        }
    }

    @Test
    fun runFacesBoundsAndBoundedReadZeroRunFacesAfterEditAcrossTenAndThousandSolids() {
        val base = box(20.0, 20.0, 10.0)
        val seedFace = base.faces.first()
        for (unrelated in listOf(10, 1_000)) {
            val carried = withUnrelatedBoxes(base, unrelated)
            carried.bounds
            carried.bounded
            val edited = carriedBody(carried, mapOf(seedFace to listOf(seedFace.withLoops(seedFace.loops))), emptyList())
            val fresh = Body(edited.faces.toList())
            FaceReads.faces = 0L
            assertEquals(fresh.bounds, edited.bounds, "bounds match ($unrelated)")
            assertEquals(fresh.bounded, edited.bounded, "bounded match ($unrelated)")
            assertEquals(0L, FaceReads.faces, "bounds/bounded must read zero RunFaces on $unrelated unrelated solids")
        }
    }

    private fun withUnrelatedBoxes(base: Body, count: Int): Body {
        val template = box(10.0, 10.0, 10.0)
        val extra = (0 until count).flatMap { i ->
            template.transformed(Transform.translation(Vec3(100.0 + 20.0 * i, 0.0, 0.0)))
                .renamed { FaceName("extra$i.${it.value}") }
                .faces
        }
        return carriedBody(Body(base.faces + extra), emptyMap(), emptyList())
    }
}
