package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.RiddenSweep
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Counted scale check for [RiddenSweep]:
 * - Constructing and rejecting or running [RiddenSweep] uses [Body.facesOn] instead of building an O(F) `facesOfEdges`
 *   map in the constructor, and scopes simplification/renaming to [facesSince] so work is identical beside 10 vs 1,000
 *   unrelated boxes.
 */
class RiddenSweepScaleWorkTest {
    private val fit = Tolerance.DEFAULT

    private fun withFarBoxes(base: Body, count: Int): Body {
        val far = (1..count).flatMap { i ->
            box(FAR_SIZE, FAR_SIZE, FAR_SIZE, Vec3(FAR_OFFSET + i * FAR_STEP, 0.0, 0.0), "far$i").faces
        }
        return Body(base.faces + far)
    }

    private fun warm(body: Body) {
        body.bounds
        body.shelledHeld.value
        body.faceLevelsHeld.value
        body.edgeLevelsHeld.value
        body.facesOfHeld.value
        body.usesOfHeld.value
        body.facesAtHeld.value
        body.calledHeld.value
        body.answeringHeld.value
        body.ranksHeld.value
    }

    @Test
    fun riddenSweepRejectDoesNotWalkUnrelatedBoxes() {
        val results = listOf(SMALL_COUNT, LARGE_COUNT).map { n ->
            val stock = withFarBoxes(box(BOX_SIZE, BOX_SIZE, BOX_SIZE, name = "b"), n)
            warm(stock)
            val top = assertNotNull(stock.faceCalled(FaceName("b.top")))
            val carried = carriedBody(stock, mapOf(top to listOf(top)), emptyList())
            val readsBefore = FaceReads.faces
            // Off-normal move rejects on line 59 without ever walking the solid's faces or edges.
            assertNull(RiddenSweep(carried, top, Vec3(1.0, 0.0, 1.0), fit).moved())
            FaceReads.faces - readsBefore
        }
        assertEquals(0L, results[0])
        assertEquals(results[0], results[1], "RiddenSweep constructor walked unrelated faces: ${results[0]} vs ${results[1]}")
    }

    @Test
    fun riddenSweepMovePreservesResultWithUnrelatedBoxes() {
        val base = box(BOX_SIZE, BOX_SIZE, BOX_SIZE, name = "b")
        val topEdges = base.faceCalled(FaceName("b.top"))!!.edges.filter { it.curve is Line }
        val filleted = Blends.fillet(base, topEdges, FILLET_RADIUS, "f", fit).orThrow()
        val results = listOf(SMALL_COUNT, LARGE_COUNT).map { n ->
            val stock = withFarBoxes(filleted, n)
            warm(stock)
            val top = assertNotNull(stock.faceCalled(FaceName("b.top")))
            val moved = assertNotNull(RiddenSweep(stock, top, Vec3(0.0, 0.0, MOVE_DISTANCE), fit).moved())
            val newTop = assertNotNull(moved.faceCalled(FaceName("b.top")))
            newTop.bounds.max.z
        }
        assertEquals(BOX_SIZE + MOVE_DISTANCE, results[0], 1e-6)
        assertEquals(results[0], results[1], 1e-6)
    }

    private companion object {
        const val BOX_SIZE = 20.0
        const val FILLET_RADIUS = 2.0
        const val MOVE_DISTANCE = 3.0
        const val FAR_SIZE = 2.0
        const val FAR_OFFSET = 500.0
        const val FAR_STEP = 10.0
        const val SMALL_COUNT = 10
        const val LARGE_COUNT = 1_000
    }
}
