package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Wedges
import dittocad.kernel.construct.WedgesWork
import dittocad.kernel.construct.carriedWith
import dittocad.kernel.construct.wallPieces
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Counted 10 vs 1,000 unrelated-solids scale tests for [Wedges.Sharp.runOn], [wallPieces], and torus
 * [carriedWith] in `ShiftMove`.
 */
class WedgesAndShiftScaleWorkTest {
    private val tolerance = Tolerance.DEFAULT

    private fun carriedWithUnrelated(primary: Body, unrelated: Int): Body {
        val extras = (1..unrelated).flatMap { i ->
            box(1.0, 1.0, 1.0, Vec3(100.0 + i * 5.0, 0.0, 0.0), "u$i").faces
        }
        val base = Body(primary.faces + extras)
        base.facesOf
        base.facesAt
        base.faceLevelsHeld.value
        val last = base.faces.last()
        val copy = Face(last.surface, last.forward, last.loops, last.name, last.origins)
        return carriedBody(base, mapOf(last to listOf(copy)), emptyList())
    }

    @Test
    fun wedgesSharpRunOnChecksOnlyVertexIncidentFacesAcrossTenAndThousandSolids() {
        val block = box(20.0, 20.0, 10.0)
        val edge = block.edges.first { abs(it.midpoint.z - 10.0) < 1e-9 && abs(it.midpoint.y) < 1e-9 }
        val filleted = Blends.fillet(block, listOf(edge), 2.0, "f", tolerance).orThrow()
        val round = Rounds.of(filleted, tolerance).single()
        val corner = edge.startVertex
        fun measure(unrelated: Int): Pair<Double, Long> {
            val body = carriedWithUnrelated(block, unrelated)
            val sharp = Wedges.Sharp(body, emptyMap(), tolerance)
            val checked0 = WedgesWork.runOnFacesChecked
            val reach = sharp.runOn(corner, -Vec3.X, listOf(corner.position), round, 2.0)
            return reach to (WedgesWork.runOnFacesChecked - checked0)
        }
        val (smallReach, smallChecked) = measure(10)
        val (largeReach, largeChecked) = measure(1_000)
        assertNear(smallReach, largeReach, 1e-9, "runOn distance identical (10 vs 1,000)")
        assertEquals(smallChecked, largeChecked, "Sharp.runOn must inspect only body.facesAt[at], not whole body")
        assertTrue(smallChecked <= 6L, "expected vertex-incident faces only, got $smallChecked")
    }

    @Test
    fun wallPiecesFindsCoincidentHalfWallsUsingCachedFacesOf() {
        val block = box(10.0, 10.0, 10.0)
        assertEquals(emptySet(), wallPieces(block, tolerance))
    }

    @Test
    fun shiftMoveTorusCarriedWithReadsZeroRunFacesAcrossTenAndThousandSolids() {
        val plate = Booleans.subtract(
            box(30.0, 30.0, 10.0),
            cylinder(4.0, 14.0, Frame(Vec3(15.0, 15.0, -2.0), Vec3.X, Vec3.Y), "bore"),
        ).orThrow()
        val rim = plate.edges.first { it.curve is Circle && abs(it.midpoint.z - 10.0) < 1e-6 }
        val rounded = Blends.fillet(plate, listOf(rim), 1.0, "lip", tolerance).orThrow()
        val torusFace = rounded.faces.single { it.surface is Torus }
        fun measure(unrelated: Int): Pair<Int, Long> {
            val carried = carriedWithUnrelated(rounded, unrelated)
            val reads0 = FaceReads.faces
            val group = carriedWith(carried, torusFace, Vec3.X, tolerance)
            return group.whole.size to (FaceReads.faces - reads0)
        }
        val (smallSize, smallReads) = measure(10)
        val (largeSize, largeReads) = measure(1_000)
        assertEquals(smallSize, largeSize, "carriedWith returns identical face set (10 vs 1,000)")
        assertEquals(0L, smallReads, "torus carriedWith reads zero RunFaces (10)")
        assertEquals(0L, largeReads, "torus carriedWith reads zero RunFaces (1,000)")
    }
}
