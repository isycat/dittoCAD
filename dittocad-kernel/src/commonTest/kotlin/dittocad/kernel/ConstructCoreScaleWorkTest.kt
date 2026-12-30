package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.HeldToBodyWork
import dittocad.kernel.construct.PassedStep
import dittocad.kernel.construct.PinchedPieces
import dittocad.kernel.construct.PinchedWork
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.SectionLoops
import dittocad.kernel.construct.SectionLoopsWork
import dittocad.kernel.construct.SectionPiece
import dittocad.kernel.construct.StepsPassed
import dittocad.kernel.construct.Traced
import dittocad.kernel.construct.WidenedBoss
import dittocad.kernel.construct.WidenedBossWork
import dittocad.kernel.construct.heldToBody
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Counted scale checks for Lane 14 construct builders: holding moved bodies to stock, finding pinched fillet pieces,
 * building section loops, checking widened boss freshness, and preserving carried RunFaces across passed steps.
 */
class ConstructCoreScaleWorkTest {
    @Test
    fun heldToBodyChecksOnlyChangedFacesAcrossTenAndThousandUnrelatedSolids() {
        val base = box(20.0, 20.0, 10.0)
        val topName = base.faces.first { (it.surface as? Plane)?.frame?.z?.z == 1.0 && it.bounds.maxZ > 9.0 }.name
        val cap = box(20.0, 20.0, 5.0, Vec3(0.0, 0.0, 10.0), "cap")
        val small = measureHeldToBody(base, cap, topName, 10)
        val large = measureHeldToBody(base, cap, topName, 1_000)
        assertTrue(small.sameBody, "outward move must keep made body without extra Boolean (10)")
        assertTrue(large.sameBody, "outward move must keep made body without extra Boolean (1,000)")
        assertEquals(small.facesChecked, large.facesChecked, "heldToBody must inspect only changed faces across 10 vs 1,000 solids")
        assertTrue(
            large.faceReads <= small.faceReads + 16L,
            "heldToBody RunFaces reads must not scale with unrelated solids: small=${small.faceReads}, large=${large.faceReads}",
        )
    }

    @Test
    fun pinchedPiecesInspectsOnlySideNeighboursAcrossTenAndThousandUnrelatedSolids() {
        val sharp = box(40.0, 30.0, 20.0)
        val upright = sharp.edges.first { it.curve is Line && abs(it.startVertex.position.z - it.endVertex.position.z) > 1e-6 }
        val rounded = Blends.fillet(sharp, listOf(upright), 3.0, "u").orThrow()
        val rounds = Rounds.of(rounded, Tolerance.DEFAULT)
        val small = measurePinched(rounded, rounds, 10)
        val large = measurePinched(rounded, rounds, 1_000)
        assertEquals(small.found, large.found, "pinched pieces must match across 10 and 1,000 unrelated solids")
        assertEquals(small.candidatesChecked, large.candidatesChecked, "candidate checks must not grow with unrelated solids")
        assertEquals(0L, small.faceReads, "PinchedPieces must not walk RunFaces on 10 unrelated solids")
        assertEquals(0L, large.faceReads, "PinchedPieces must not walk RunFaces on 1,000 unrelated solids")
    }

    @Test
    fun sectionLoopsCornersAndWalksScaleLinearlyFromTenToThousandPieces() {
        val small = measurePolygonLoops(10)
        val large = measurePolygonLoops(1_000)
        assertEquals(1, small.loops)
        assertEquals(1, large.loops)
        assertEquals(10, small.segments)
        assertEquals(1_000, large.segments)
        assertEquals(10L, small.walkChecks, "10-piece loop must take 10 walk checks")
        assertEquals(1_000L, large.walkChecks, "1,000-piece loop must take 1,000 walk checks")
        assertTrue(
            large.cornerChecks <= 8L * 1_000L,
            "1,000-piece corner indexing must stay O(P), got ${large.cornerChecks}",
        )
    }

    @Test
    fun widenedBossFreshChecksStayBoundedAcrossTenAndThousandUnrelatedSolids() {
        val plate = Booleans.union(
            box(40.0, 40.0, 10.0),
            cylinder(5.0, 10.0, Frame(Vec3(20.0, 20.0, 10.0), Vec3.X, Vec3.Y), "boss"),
        ).orThrow()
        val wider = cylinder(7.0, 10.0, Frame(Vec3(20.0, 20.0, 10.0), Vec3.X, Vec3.Y), "wider")
        val small = measureWidenedFresh(plate, wider, 10)
        val large = measureWidenedFresh(plate, wider, 1_000)
        assertEquals(small.freshCount, large.freshCount, "fresh point count must match across 10 and 1,000 unrelated solids")
        assertEquals(small.edgeChecks, large.edgeChecks, "fresh edge proximity checks must not grow with unrelated solids")
    }

    @Test
    fun stepsPassedResultPreservesRunFacesAcrossTenAndThousandUnrelatedSolids() {
        val plate = Booleans.subtract(
            box(40.0, 30.0, 10.0),
            box(8.0, 8.0, 4.0, Vec3(16.0, 11.0, 6.0), "pocket"),
        ).orThrow()
        val top = plate.faces.first { (it.surface as? Plane)?.frame?.z?.z == 1.0 && it.bounds.maxZ > 9.0 }
        val topPlane = top.surface as Plane
        val shifted = topPlane.copy(frame = topPlane.frame.copy(origin = topPlane.frame.origin + Vec3(0.0, 0.0, -6.0)))
        val steps = StepsPassed.of(
            listOf(top),
            plate.facesOf,
            { if (it === top) shifted else it.surface },
            { it !== top },
            Tolerance.DEFAULT,
        )
        assertEquals(1, steps.size)
        val small = measureStepsResult(plate, steps, 10)
        val large = measureStepsResult(plate, steps, 1_000)
        assertEquals(0L, small.faceReads, "StepsPassed.result must not walk RunFaces on 10 unrelated solids")
        assertEquals(0L, large.faceReads, "StepsPassed.result must not walk RunFaces on 1,000 unrelated solids")
        assertEquals(small.changedFaces, large.changedFaces, "changed faces count must match across 10 and 1,000 unrelated solids")
        assertEquals(4, small.changedFaces)
    }

    private data class HeldStats(val sameBody: Boolean, val facesChecked: Long, val faceReads: Long)

    private fun measureHeldToBody(base: Body, cap: Body, topName: FaceName, unrelated: Int): HeldStats {
        val body = withUnrelatedBoxes(base, unrelated)
        val made = Booleans.union(body, cap, Tolerance.DEFAULT).orThrow()
        HeldToBodyWork.facesChecked = 0L
        FaceReads.faces = 0L
        val result = heldToBody(made, body, topName, Vec3(0.0, 0.0, 5.0), Tolerance.DEFAULT)
        val checked = HeldToBodyWork.facesChecked
        val reads = FaceReads.faces
        assertSame(made, result)
        return HeldStats(result === made, checked, reads)
    }

    private data class PinchedStats(val found: Set<FaceName>, val candidatesChecked: Long, val faceReads: Long)

    private fun measurePinched(rounded: Body, rounds: List<Round>, unrelated: Int): PinchedStats {
        val body = withUnrelatedBoxes(rounded, unrelated)
        PinchedWork.candidatesChecked = 0L
        FaceReads.faces = 0L
        val found = PinchedPieces.of(body, rounds, Tolerance.DEFAULT)
        return PinchedStats(found, PinchedWork.candidatesChecked, FaceReads.faces)
    }

    private data class LoopStats(val loops: Int, val segments: Int, val cornerChecks: Long, val walkChecks: Long)

    private fun measurePolygonLoops(sides: Int): LoopStats {
        val radius = 100.0
        val pts = List(sides) { i ->
            val angle = 2.0 * PI * i / sides
            Vec2(radius * cos(angle), radius * sin(angle))
        }
        val pieces = List(sides) { i ->
            val a = pts[i]
            val b = pts[(i + 1) % sides]
            val dir = (b - a).let { it * (1.0 / it.length) }
            SectionPiece(Traced.Line(a, dir), listOf(a, b), (a + b) * 0.5, listOf(FaceName("w$i")))
        }
        SectionLoopsWork.cornerChecks = 0L
        SectionLoopsWork.walkChecks = 0L
        val loops = SectionLoops(1e-6, 1e-6) { Vec3(it.x, it.y, 0.0) }.loops(pieces)
        return LoopStats(loops.size, loops.single().path.segments.size, SectionLoopsWork.cornerChecks, SectionLoopsWork.walkChecks)
    }

    private data class FreshStats(val freshCount: Int, val edgeChecks: Long)

    private fun measureWidenedFresh(plate: Body, wider: Body, unrelated: Int): FreshStats {
        val body = withUnrelatedBoxes(plate, unrelated)
        val made = Booleans.union(body, wider, Tolerance.DEFAULT).orThrow()
        WidenedBossWork.edgeChecks = 0L
        val fresh = WidenedBoss.fresh(body, made, Tolerance.DEFAULT)
        return FreshStats(fresh.size, WidenedBossWork.edgeChecks)
    }

    private data class StepsStats(val faceReads: Long, val changedFaces: Int)

    private fun measureStepsResult(plate: Body, steps: List<PassedStep>, unrelated: Int): StepsStats {
        val body = withUnrelatedBoxes(plate, unrelated)
        FaceReads.faces = 0L
        val result = StepsPassed(body, steps, "refused").result()
        val reads = FaceReads.faces
        return StepsStats(reads, result.facesSince(body).size)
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
