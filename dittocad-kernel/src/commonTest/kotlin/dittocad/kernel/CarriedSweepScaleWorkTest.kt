package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.withoutCutOff
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.OneSeam
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.RunFaces
import dittocad.kernel.topology.anyFaceHoldingMeeting
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesHoldingMeeting
import dittocad.kernel.topology.facesHoldingWhere
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Counted scale checks for carried-body optimizations: carried holdLevelsHeld in holding queries,
 * carried OneSeam gap closing, and O(1) carried shell counts in withoutCutOff across 10 vs 1,000 unrelated solids.
 */
class CarriedSweepScaleWorkTest {
    @Test
    fun facesHoldingMeetingAndWhereReadZeroRunFacesAfterEditAcrossTenAndThousandSolids() {
        val base = box(20.0, 20.0, 10.0)
        val seedFace = base.faces.first()
        for (unrelated in listOf(10, 1_000)) {
            val carried = withUnrelatedBoxes(base, unrelated)
            carried.holdLevelsHeld.value
            val edited = carriedBody(carried, mapOf(seedFace to listOf(seedFace.withLoops(seedFace.loops))), emptyList())
            FaceReads.faces = 0L
            val near = edited.facesHoldingMeeting(base.bounds, 1e-6)
            val any = edited.anyFaceHoldingMeeting(base.bounds, 1e-6)
            val where = edited.facesHoldingWhere { it.overlaps(base.bounds, 1e-6) }
            assertEquals(6, near.size, "facesHoldingMeeting must find the 6 local box faces ($unrelated)")
            assertTrue(any, "anyFaceHoldingMeeting must match ($unrelated)")
            assertEquals(6, where.size, "facesHoldingWhere must find the 6 local box faces ($unrelated)")
            assertEquals(0L, FaceReads.faces, "holding queries must read zero RunFaces on $unrelated unrelated solids")
        }
    }

    @Test
    fun oneSeamReadsZeroRunFacesAndPreservesRunFacesAcrossTenAndThousandSolids() {
        val sharp = box(20.0, 20.0, 10.0)
        val axis = Vec3(0.0, 1.0, 1.0).normalized()
        val notchSphere = Solids.revolve(
            Profile(
                ProfileLoop.Path(
                    Vec2(0.0, -2.0),
                    listOf(Segment.ArcTo(Vec2(0.0, 2.0), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -2.0))),
                ),
            ),
            Frame(Vec3(10.0, 0.0, 10.0), Vec3.X, axis),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            TWO_PI,
            "notch",
        ).orThrow()
        val notched = Booleans.subtract(sharp, notchSphere, Tolerance.DEFAULT).orThrow()
        val notchNames = notched.faces.filter { it.surface is Sphere }.map { it.name }.toSet()
        val small = measureOneSeam(notched, notchNames, 10)
        val large = measureOneSeam(notched, notchNames, 1_000)
        assertTrue(small.isRunFaces, "OneSeam must preserve RunFaces (10)")
        assertTrue(large.isRunFaces, "OneSeam must preserve RunFaces (1,000)")
        assertEquals(0L, small.faceReads, "OneSeam must read zero RunFaces on 10 unrelated solids")
        assertEquals(0L, large.faceReads, "OneSeam must read zero RunFaces on 1,000 unrelated solids")
        assertNear(8.0 * PI / 3.0, small.volumeAdded, 1e-5, "OneSeam restored quarter-sphere volume (10)")
        assertNear(small.volumeAdded, large.volumeAdded, 1e-9, "OneSeam volume identical (10 vs 1,000)")
    }

    @Test
    fun withoutCutOffUsesCarriedShellCountWithoutWalkingRunFaces() {
        val sharp = box(20.0, 20.0, 10.0)
        val upright = sharp.edges.first { it.curve is Line && abs(it.startVertex.position.z - it.endVertex.position.z) > 1e-6 }
        val filleted = Blends.fillet(sharp, listOf(upright), 2.0, "f").orThrow()
        for (unrelated in listOf(10, 1_000)) {
            val before = withUnrelatedBoxes(sharp, unrelated)
            val after = withUnrelatedBoxes(filleted, unrelated)
            FaceReads.faces = 0L
            val kept = after.withoutCutOff(before, "f")
            assertSame(after, kept)
            assertEquals(0L, FaceReads.faces, "withoutCutOff must read zero RunFaces on $unrelated unrelated solids")
        }
    }

    private data class OneSeamStats(val isRunFaces: Boolean, val faceReads: Long, val volumeAdded: Double)

    private fun measureOneSeam(notched: Body, notchNames: Set<FaceName>, unrelated: Int): OneSeamStats {
        val carried = withUnrelatedBoxes(notched, unrelated)
        val taken = notchNames.flatMapTo(LinkedHashSet()) { carried.facesCalled(it) }
        FaceReads.faces = 0L
        val healed = assertNotNull(OneSeam(carried, taken, Tolerance.DEFAULT).result())
        val reads = FaceReads.faces
        val added = MassProperties.taken(healed, carried, notched.bounds)
        return OneSeamStats(healed.faces is RunFaces, reads, added)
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
