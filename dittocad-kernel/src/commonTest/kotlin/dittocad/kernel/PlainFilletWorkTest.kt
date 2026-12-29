package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Plain-fillet retries must not repeat identical cuts or rebuilds: a failed smooth-edge fillet routed through
 * [Blends.filletMade] shares one [RoundTries] scope across chain resize and apart fallback instead of repeating
 * closing and put-back, and a notched section cut whose open wedges gain no new held ends does not re-run its
 * Booleans. Work scales only with the local solid, independent of unrelated solids in the document.
 */
class PlainFilletWorkTest {
    /** A thin block with a single filleted top edge whose oversized resize fails. */
    private fun filletedPlate(): Pair<Body, FaceName> {
        val block = Solids.box(Vec3(BLOCK_X, BLOCK_Y, BLOCK_Z), "b").orThrow()
        val edge = Blends.edgesBetween(block, FaceName("b.top"), FaceName("b.side0"))
        val filleted = Blends.filletMade(block, edge, INITIAL_RADIUS, "r").orThrow()
        val roundFace = filleted.faces.single { it.surface is Cylinder }.name
        return filleted to roundFace
    }

    /** A stepped block where an oversized convex fillet on the low top edge notches the upright wall. */
    private fun steppedBlock(): Body {
        val base = Solids.box(Vec3(STEP_BASE_X, STEP_Y, STEP_BASE_Z), "base").orThrow()
        val wall = Solids.box(
            Vec3(STEP_WALL_X, STEP_Y, STEP_WALL_Z),
            "wall",
            Frame(Vec3(0.0, 0.0, STEP_BASE_Z), Vec3.X, Vec3.Y),
        ).orThrow()
        return Booleans.union(base, wall, Tolerance.DEFAULT).orThrow()
    }

    private fun withUnrelated(body: Body, count: Int): Body {
        val boxes = (0 until count).map { i ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "u$i", Frame(Vec3(OFFSET_X + i * STEP_X, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        }
        return Body(body.faces + boxes.flatMap { it.faces })
    }

    @Test
    fun failedSmoothEdgeRounderClosesOnceAndScalesIndependently() {
        fun measured(unrelated: Int): Pair<Long, Long> {
            val (plate, roundFace) = filletedPlate()
            val body = withUnrelated(plate, unrelated)
            val rail = Blends.edgesBetween(body, roundFace, FaceName("b.top"))
            val closingsBefore = RoundWork.closings
            val boolsBefore = BooleanWork.runs
            val out = Blends.filletMade(body, rail, TOO_LARGE_RADIUS, "r2")
            assertIs<Outcome.Failed>(out)
            return (RoundWork.closings - closingsBefore) to (BooleanWork.runs - boolsBefore)
        }
        val small = measured(SMALL_DOC)
        assertTrue(small.first <= 1L, "failed smooth-edge rounder should close at most once, got ${small.first}")
        assertEquals(small, measured(LARGE_DOC), "failed smooth-edge rounder work must not grow with unrelated solids")
    }

    @Test
    fun convexFilletOnStepWithHeldEndStillSucceedsAndScalesIndependently() {
        fun measured(unrelated: Int): Long {
            val stock = withUnrelated(steppedBlock(), unrelated)
            val farEdge = Blends.edgesBetween(stock, FaceName("base.top"), FaceName("base.side1"))
            val boolsBefore = BooleanWork.runs
            val made = assertIs<Outcome.Done<Body>>(Blends.filletMade(stock, farEdge, STEP_FILLET, "f")).value
            assertTrue(made.faces.any { it.name.value.startsWith("f[") })
            return BooleanWork.runs - boolsBefore
        }
        assertEquals(measured(SMALL_DOC), measured(LARGE_DOC), "fillet work must not grow with unrelated solids")
    }

    private companion object {
        const val BLOCK_X = 10.0
        const val BLOCK_Y = 10.0
        const val BLOCK_Z = 2.0
        const val INITIAL_RADIUS = 0.5
        const val TOO_LARGE_RADIUS = 15.0
        const val STEP_BASE_X = 10.0
        const val STEP_Y = 6.0
        const val STEP_BASE_Z = 2.0
        const val STEP_WALL_X = 4.0
        const val STEP_WALL_Z = 3.0
        const val STEP_FILLET = 0.5
        const val OFFSET_X = 100.0
        const val STEP_X = 3.0
        const val SMALL_DOC = 10
        const val LARGE_DOC = 1_000
    }
}
