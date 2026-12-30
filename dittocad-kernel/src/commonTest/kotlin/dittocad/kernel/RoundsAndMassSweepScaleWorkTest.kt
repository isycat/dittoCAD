package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.OutwardShells
import dittocad.kernel.construct.joinedAt
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.RunFaces
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Counted 10 vs 1,000 scale tests for carried [joinedAt] and [OutwardShells] input checks.
 */
class RoundsAndMassSweepScaleWorkTest {
    private val tolerance = Tolerance.DEFAULT

    private fun carriedWithUnrelated(primary: Body, unrelated: Int): Body {
        val extras = (1..unrelated).flatMap { i ->
            box(1.0, 1.0, 1.0, Vec3(100.0 + i * 5.0, 0.0, 0.0), "u$i").faces
        }
        val base = Body(primary.faces + extras)
        base.facesOf
        base.facesAt
        base.shelledHeld.value
        base.faceLevelsHeld.value
        val last = base.faces.last()
        val copy = Face(last.surface, last.forward, last.loops, last.name, last.origins)
        return carriedBody(base, mapOf(last to listOf(copy)), emptyList())
    }

    private fun boxWithSplitEdge(): Pair<Body, Vertex> {
        val block = box(20.0, 20.0, 10.0, Vec3.ZERO, "part")
        val target = block.edges.first { abs(it.midpoint.z - 10.0) < 1e-9 && abs(it.midpoint.y) < 1e-9 }
        val mid = Vertex(target.midpoint)
        val a = target.startVertex
        val b = target.endVertex
        val e1 = Edge(Line(a.position, (mid.position - a.position).normalized()), 0.0, a.position.distanceTo(mid.position), a, mid)
        val e2 = Edge(Line(mid.position, (b.position - mid.position).normalized()), 0.0, mid.position.distanceTo(b.position), mid, b)
        fun splitLoop(loop: Loop): Loop = Loop(
            loop.coedges.flatMap { use ->
                when {
                    use.edge !== target -> listOf(use)
                    use.forward -> listOf(Coedge(e1, true), Coedge(e2, true))
                    else -> listOf(Coedge(e2, false), Coedge(e1, false))
                }
            },
        )
        val replaced = block.facesOn(target).associateWith { face ->
            listOf(Face(face.surface, face.forward, face.loops.map(::splitLoop), face.name, face.origins))
        }
        return carriedBody(block, replaced, emptyList()) to mid
    }

    @Test
    fun joinedAtReadsZeroRunFacesAcrossTenAndThousandSolids() {
        val (splitBox, mid) = boxWithSplitEdge()
        fun measure(unrelated: Int): Triple<Boolean, Int, Long> {
            val carried = carriedWithUnrelated(splitBox, unrelated)
            val reads0 = FaceReads.faces
            val joined = carried.joinedAt(setOf(mid), tolerance)
            val reads = FaceReads.faces - reads0
            return Triple(joined.faces is RunFaces, carried.facesOf.size - joined.facesOf.size, reads)
        }
        val small = measure(10)
        val large = measure(1_000)
        assertTrue(small.first && large.first, "joinedAt preserves RunFaces")
        assertEquals(1, small.second, "joinedAt merges split edge (10)")
        assertEquals(1, large.second, "joinedAt merges split edge (1,000)")
        assertEquals(0L, small.third, "joinedAt reads zero RunFaces (10)")
        assertEquals(0L, large.third, "joinedAt reads zero RunFaces (1,000)")
    }

    @Test
    fun outwardShellsMissingInputAndTakenVolumeScaleAcrossTenAndThousandSolids() {
        val target = box(20.0, 20.0, 10.0, Vec3.ZERO, "part")
        val tool = box(4.0, 4.0, 4.0, Vec3(8.0, 8.0, 8.0), "pocket")
        fun measure(unrelated: Int): Triple<Boolean, Double, Long> {
            val before = carriedWithUnrelated(target, unrelated)
            val reads0 = FaceReads.faces
            val failed = OutwardShells.shell(before, 1.0, setOf(FaceName("missing")), "s", tolerance)
            val missingReads = FaceReads.faces - reads0
            assertEquals(0L, missingReads, "missing face check reads zero RunFaces ($unrelated)")
            val cut = Booleans.subtract(before, tool, tolerance).orThrow()
            val reads1 = FaceReads.faces
            val taken = MassProperties.taken(before, cut, target.bounds)
            return Triple(failed is Outcome.Failed, taken, FaceReads.faces - reads1)
        }
        val small = measure(10)
        val large = measure(1_000)
        assertTrue(small.first && large.first)
        assertNear(32.0, small.second, 1e-6, "pocket volume taken (10)")
        assertNear(small.second, large.second, 1e-9, "pocket volume identical (10 vs 1,000)")
        assertEquals(small.third, large.third, "MassProperties.taken reads identical RunFaces for 10 vs 1,000 solids")
    }
}
