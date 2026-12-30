package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MeasureWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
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
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExactUnclosedWorkTest {
    private val fit = Tolerance.DEFAULT

    private fun planarSquare(name: String, origin: Vec3, size: Double): Face {
        val corners = listOf(
            Vertex(origin),
            Vertex(origin + Vec3.X * size),
            Vertex(origin + Vec3.X * size + Vec3.Y * size),
            Vertex(origin + Vec3.Y * size),
        )
        val coedges = corners.indices.map { i ->
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            val d = b.position - a.position
            Coedge(Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b), true)
        }
        return Face(Plane(Frame(origin, Vec3.X, Vec3.Y)), true, listOf(Loop(coedges)), FaceName(name))
    }

    /** A closed 10x10x10 box with one slightly loose edge (stray = [stray]) and a tiny face sliver so balanced() is false. */
    private fun looseBox(offsetY: Double, stray: Double, sliver: Double): Body {
        val box = Solids.box(Vec3(10.0, 10.0, 10.0), "loose", Frame(Vec3(0.0, offsetY, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val top = box.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.9 }
        val targetEdge = top.edges.first()
        val looseEdge = Edge(
            targetEdge.curve,
            targetEdge.start,
            targetEdge.end,
            Vertex(targetEdge.startVertex.position + Vec3(0.0, 0.0, stray)),
            targetEdge.endVertex,
        )
        val faces = box.faces.map { face ->
            if (face.edges.any { it === targetEdge }) {
                val loops = face.loops.map { loop ->
                    Loop(loop.coedges.map { c -> if (c.edge === targetEdge) c.copy(edge = looseEdge) else c })
                }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            } else {
                face
            }
        }
        val extra = if (sliver > 0.0) {
            listOf(planarSquare("sliver", Vec3(1.0, offsetY + 1.0, 10.0), sliver))
        } else {
            emptyList()
        }
        return Body(faces + extra)
    }

    /** Replaces [top] with a plane tilted by [tilt] radians about its center (staying within its loose edge tolerance). */
    private fun tiltedTop(top: Face, tilt: Double, tag: String): Face {
        val plane = top.surface as Plane
        val origin = top.bounds.center
        val x = plane.frame.x * cos(tilt) + plane.frame.z * sin(tilt)
        val z = -plane.frame.x * sin(tilt) + plane.frame.z * cos(tilt)
        return Face(Plane(Frame.fromZ(origin, z, x)), top.forward, top.loops, FaceName(tag), top.origins)
    }

    @Test
    fun looseCarriedCandidatesScaleIndependentlyOfUnrelatedBoxes() {
        fun candidateWork(count: Int, offsetY: Double): Pair<Long, Long> {
            val stray = 5e-4
            val baseBox = Solids.box(Vec3(10.0, 10.0, 10.0), "base", Frame(Vec3(0.0, offsetY, 0.0), Vec3.X, Vec3.Y)).orThrow()
            val top = baseBox.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.9 }
            val far = List(count) { i ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", Frame(Vec3(30.0 + 2.0 * i, offsetY, 0.0), Vec3.X, Vec3.Y)).orThrow()
            }
            val before = Body(baseBox.faces + far.flatMap { it.faces })
            val tol = Tolerance(linear = stray)
            // Candidate 1 warms before's cached closure sums once (mirrors candidate 1 of a multi-try loose STEP edit).
            val warmCand = carriedBody(before, mapOf(top to listOf(tiltedTop(top, 1e-5, "warm"))), emptyList())
            assertEquals(emptyList(), BodyCheck.findingsSince(warmCand, listOf(before), tol))

            // Candidate 2 tilts top by 2e-5 rad: |delta facing| / 3 ~= 6.7e-4 >> MEASURED * 100, so balanced() is false
            // and unclosed() must evaluate the exact closure check incrementally from before's cached sums.
            val cand2 = carriedBody(before, mapOf(top to listOf(tiltedTop(top, 2e-5, "cand2"))), emptyList())
            val ptsBefore = MeasureWork.points
            val readsBefore = FaceReads.faces
            assertTrue(BodyCheck.wholeSince(cand2, listOf(before), tol), "cand2 should pass wholeSince")
            val pts = MeasureWork.points - ptsBefore
            val reads = FaceReads.faces - readsBefore
            return pts to reads
        }

        val (pts10, reads10) = candidateWork(10, offsetY = 0.0)
        val (pts1000, reads1000) = candidateWork(1_000, offsetY = 50.0)
        assertTrue(pts10 > 0L, "expected measured points > 0, got $pts10")
        assertEquals(pts10, pts1000)
        assertEquals(reads10, reads1000)
    }

    @Test
    fun exactRefusalParityWhenBeforeIsNearAllowedAndDeltaPushesOver() {
        // Box 10x10x10 with stray = 1e-4: shift = sqrt(300), edges = 120, gap allow ~= sqrt(300) * 1e-4 * 120 / 3 ~= 0.06928.
        // A face of area a with normal +Z contributes |change| = 10 * a / 3.
        // Choose beforeGapArea so |change(before)| ~= 0.85 * allowed(before), then deltaArea pushes |change(result)| ~= 1.15 * allowed.
        val stray = 1e-4
        val shift = sqrt(300.0)
        val approxAllowed = shift * stray * 120.0 / 3.0
        val beforeSide = sqrt(0.85 * approxAllowed * 3.0 / 10.0)
        val deltaSide = sqrt(0.30 * approxAllowed * 3.0 / 10.0)

        val before = looseBox(offsetY = 0.0, stray = stray, sliver = beforeSide)
        val beforeMoved = BodyCheck.findingsSince(before, emptyList(), fit).filter { "when it is moved" in it.message }
        assertEquals(emptyList(), beforeMoved, "before should be accepted under unclosed")

        // Carried edit adds deltaSide^2 facing +Z: small enough on its own to pass a relaxed balanced(),
        // but together with before's existing facing it exceeds allowed(result) and MUST be refused.
        val result = carriedBody(
            before,
            emptyMap(),
            listOf(planarSquare("delta", Vec3(5.0, 5.0, 10.0), deltaSide)),
        )
        val fullRefusal = BodyCheck.findingsSince(Body(result.faces), emptyList(), fit).filter { "when it is moved" in it.message }
        val carriedRefusal = BodyCheck.findingsSince(result, listOf(before), fit).filter { "when it is moved" in it.message }

        assertTrue(fullRefusal.isNotEmpty(), "full unclosed must refuse result")
        assertEquals(fullRefusal.map { it.message }, carriedRefusal.map { it.message })
    }
}
