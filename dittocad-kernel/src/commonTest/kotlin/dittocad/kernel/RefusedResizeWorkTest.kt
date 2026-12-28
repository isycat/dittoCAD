package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A refused fillet resize remembers each closing, removal, wedge and in-place try for the length of the edit, failures
 * included, so fallback routes and unrelated faces do not repeat identical work.
 */
class RefusedResizeWorkTest {
    private fun singleFilletBlock(): Body {
        val block = Solids.box(Vec3(10.0, 10.0, 10.0), "box").orThrow()
        val edge = block.edges.first { it.startVertex.position.z == 10.0 && it.endVertex.position.z == 10.0 }
        return Blends.fillet(block, listOf(edge), 1.0, "edge").orThrow()
    }

    private fun roundedBlock(): Body {
        val block = Solids.box(Vec3(10.0, 10.0, 10.0), "box").orThrow()
        val topEdges = block.edges.filter { it.startVertex.position.z == 10.0 && it.endVertex.position.z == 10.0 }
        return Blends.fillet(block, topEdges, 1.0, "top").orThrow()
    }

    private fun unrelatedBoxes(count: Int): List<Body> = (0 until count).map { i ->
        val at = Frame.WORLD.copy(origin = Vec3(50.0 + i * 20.0, 0.0, 0.0))
        Solids.box(Vec3(5.0, 5.0, 5.0), "other$i", at).orThrow()
    }

    @Test
    fun refusedResizeDoesNotRepeatInPlaceOrClosingWork() {
        val single = singleFilletBlock()
        val singleFillet = single.faces.first { it.surface is Cylinder }.name
        val singleInPlaceBefore = RoundWork.inPlaceTries
        val singleClosingsBefore = RoundWork.closings
        val singleAlone = Rounds.resize(single, setOf(singleFillet), 20.0, alone = true)
        assertIs<Outcome.Failed>(singleAlone, "a radius larger than the block is refused")
        assertEquals(1L, RoundWork.inPlaceTries - singleInPlaceBefore, "crossed and runsOut do not repeat an identical in-place try")
        assertEquals(1L, RoundWork.closings - singleClosingsBefore, "bareOnceMore and takenApart reuse the single closing")

        val fresh = roundedBlock()
        val moveFillet = fresh.faces.first { it.surface is Cylinder }.name
        val moveClosingsBefore = RoundWork.closings
        val moved = Shells.moveFace(fresh, moveFillet, -8.0)
        assertIs<Outcome.Failed>(moved, "moving the fillet past the block width is refused")
        val moveClosings = RoundWork.closings - moveClosingsBefore
        assertTrue(moveClosings <= 2L, "alone retry reuses the chain closing from the chain resize, got $moveClosings")
    }

    @Test
    fun refusedResizeWorkDoesNotGrowWithUnrelatedSolids() {
        fun measure(extra: Int): Triple<Long, Long, Long> {
            val part = roundedBlock()
            val fillet = part.faces.first { it.surface is Cylinder }.name
            val body = Body(part.faces + unrelatedBoxes(extra).flatMap { it.faces })
            val closingsBefore = RoundWork.closings
            val inPlaceBefore = RoundWork.inPlaceTries
            val boolsBefore = Booleans.runs
            val out = Rounds.resize(body, setOf(fillet), 20.0, alone = true)
            assertIs<Outcome.Failed>(out, "refused with $extra unrelated boxes")
            return Triple(
                RoundWork.closings - closingsBefore,
                RoundWork.inPlaceTries - inPlaceBefore,
                Booleans.runs - boolsBefore,
            )
        }

        val small = measure(10)
        val large = measure(1000)
        assertEquals(small, large, "closings, in-place tries and Booleans stay identical from 10 to 1,000 unrelated boxes")
    }
}
