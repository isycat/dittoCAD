package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.CutRuns
import dittocad.kernel.construct.CutRunsWork
import dittocad.kernel.construct.SectorEdges
import dittocad.kernel.construct.SectorEdgesWork
import dittocad.kernel.construct.SlidCorners
import dittocad.kernel.construct.TangentShoulder
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Counted scale checks for Lane 18 construct builders: CutRuns naming, SectorEdges shared-edge lookup, SlidCorners
 * incident-edge lookup, and TangentShoulder corner lookup without walking carried RunFaces or building whole-body edges.
 */
class ConstructRestScaleWorkTest {
    @Test
    fun cutRunsNamedScansOnlyChangedFacesAcrossTenAndThousandUnrelatedSolids() {
        val stock = box(20.0, 20.0, 10.0)
        val cutter = box(6.0, 6.0, 10.0, Vec3(14.0, 14.0, 0.0), "cut-run:cut")
        val small = measureCutRunsNamed(stock, cutter, 10)
        val large = measureCutRunsNamed(stock, cutter, 1_000)
        assertEquals(small.scanned, large.scanned, "CutRuns.named must scan only faces changed since base")
        assertEquals(small.changedAfter, large.changedAfter, "CutRuns.named must preserve RunFaces diff across 10 vs 1,000 solids")
        assertTrue(
            large.faceReads <= small.faceReads + 16L,
            "CutRuns.named RunFaces reads must not grow with unrelated solids: small=${small.faceReads}, large=${large.faceReads}",
        )
    }

    @Test
    fun sectorEdgesBetweenChecksOnlyFaceEdgesAcrossTenAndThousandUnrelatedSolids() {
        val stock = box(20.0, 20.0, 10.0)
        val topName = stock.faces.first { (it.surface as? Plane)?.frame?.z?.z == 1.0 && it.bounds.maxZ > 9.0 }.name
        val bottomName = stock.faces.first { (it.surface as? Plane)?.frame?.z?.z == 1.0 && it.bounds.maxZ < 1.0 }.name
        val sideName = stock.faces.first { abs((it.surface as? Plane)?.frame?.z?.x ?: 0.0) > 0.9 && it.bounds.maxX > 19.0 }.name
        val small = measureSectorEnd(stock, topName, bottomName, sideName, 10)
        val large = measureSectorEnd(stock, topName, bottomName, sideName, 1_000)
        assertTrue(small.edgeChecks > 0L, "SectorEdges.between must execute during test")
        assertEquals(small.edgeChecks, large.edgeChecks, "SectorEdges.between edge checks must not grow with unrelated solids")
        assertEquals(0L, small.faceReads, "SectorEdges.between must not walk RunFaces on 10 unrelated solids")
        assertEquals(0L, large.faceReads, "SectorEdges.between must not walk RunFaces on 1,000 unrelated solids")
    }

    @Test
    fun slidCornersDoesNotBuildWholeBodyEdgesAcrossTenAndThousandUnrelatedSolids() {
        val cyl = cylinder(10.0, 20.0, Frame.WORLD, "cyl")
        val topCircle = cyl.edges.first { it.curve is Circle && it.midpoint.z > 19.0 }
        val bevelled = Blends.chamfer(cyl, listOf(topCircle), 2.0, "ch").orThrow()
        val sliced = Booleans.subtract(bevelled, box(20.0, 20.0, 30.0, Vec3(7.0, -10.0, -5.0), "slice")).orThrow()
        val coneName = sliced.faces.first { it.surface is Cone }.name
        val small = measureSlidCorners(sliced, coneName, 10)
        val large = measureSlidCorners(sliced, coneName, 1_000)
        assertEquals(small, large, "SlidCorners RunFaces reads must not grow with unrelated solids")
        assertTrue(large <= 32L, "SlidCorners must inspect only local faces, got $large")
    }

    @Test
    fun tangentShoulderDoesNotBuildWholeBodyEdgesAcrossTenAndThousandUnrelatedSolids() {
        val shaft = cylinder(10.0, 20.0, Frame.WORLD, "shaft")
        val block = box(10.0, 10.0, 10.0, Vec3.ZERO, "shoulder")
        val joined = Booleans.union(shaft, block).orThrow()
        val shoulderFace = joined.faces.first { face ->
            (face.surface as? Plane)?.let { abs(it.frame.z.z) > 0.9 && abs(face.bounds.maxZ - 10.0) < 1e-6 } == true &&
                face.edges.any { it.curve is Circle }
        }
        val small = measureTangentShoulder(joined, shoulderFace.name, 10)
        val large = measureTangentShoulder(joined, shoulderFace.name, 1_000)
        val expectedAdded = 2.0 * (100.0 - 25.0 * PI)
        assertNear(expectedAdded, small.volumeAdded, 1e-5, "tangent shoulder added volume (10)")
        assertNear(small.volumeAdded, large.volumeAdded, 1e-9, "tangent shoulder volume identical (10 vs 1,000)")
        assertEquals(small.faceReads, large.faceReads, "TangentShoulder RunFaces reads must not grow with unrelated solids")
        assertTrue(large.faceReads <= 32L, "TangentShoulder must inspect only local changed faces, got ${large.faceReads}")
    }

    private data class CutRunsStats(val scanned: Long, val faceReads: Long, val changedAfter: Int)

    private fun measureCutRunsNamed(stock: Body, cutter: Body, unrelated: Int): CutRunsStats {
        val base = withUnrelatedBoxes(stock, unrelated)
        val cut = Booleans.subtract(base, cutter, Tolerance.DEFAULT).orThrow()
        CutRunsWork.facesScanned = 0L
        FaceReads.faces = 0L
        val named = CutRuns.named(cut, base, base)
        val scanned = CutRunsWork.facesScanned
        val reads = FaceReads.faces
        return CutRunsStats(scanned, reads, named.facesSince(base).size)
    }

    private data class SectorStats(val edgeChecks: Long, val faceReads: Long)

    private fun measureSectorEnd(stock: Body, topName: FaceName, bottomName: FaceName, sideName: FaceName, unrelated: Int): SectorStats {
        val body = withUnrelatedBoxes(stock, unrelated)
        val top = assertNotNull(body.faceCalled(topName))
        val bottom = assertNotNull(body.faceCalled(bottomName))
        val side = assertNotNull(body.faceCalled(sideName))
        val upper = side.edges.first { top in body.facesOn(it) }.startVertex
        val lower = side.edges.first { bottom in body.facesOn(it) }.startVertex
        SectorEdgesWork.edgeChecks = 0L
        FaceReads.faces = 0L
        SectorEdges(body, Tolerance.DEFAULT).end(top, bottom, side, upper, lower)
        return SectorStats(SectorEdgesWork.edgeChecks, FaceReads.faces)
    }

    private fun measureSlidCorners(sliced: Body, coneName: FaceName, unrelated: Int): Long {
        val body = withUnrelatedBoxes(sliced, unrelated)
        val cone = assertNotNull(body.faceCalled(coneName))
        FaceReads.faces = 0L
        SlidCorners(body, cone, Tolerance.DEFAULT).moved(-0.5)
        return FaceReads.faces
    }

    private data class ShoulderStats(val volumeAdded: Double, val faceReads: Long)

    private fun measureTangentShoulder(joined: Body, faceName: FaceName, unrelated: Int): ShoulderStats {
        val body = withUnrelatedBoxes(joined, unrelated)
        val face = assertNotNull(body.faceCalled(faceName))
        FaceReads.faces = 0L
        val shifted = assertNotNull(TangentShoulder(body, Tolerance.DEFAULT).shifted(face, Vec3(0.0, 0.0, 2.0)))
        val reads = FaceReads.faces
        val added = MassProperties.taken(shifted, body, joined.bounds)
        return ShoulderStats(added, reads)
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
