package dittocad.kernel

import dittocad.kernel.blend.MadeUpEnds
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * How often faces are run on to close over one taken off: once for each way of closing where none closes, not once more to
 * say why; and once for the flat end of a cutter that comes off but takes too much of its fillet with it, not once more
 * when the ends are taken one by one.
 */
class EndsClosedOnceWorkTest {
    private fun closings(work: () -> Unit): Long = MoveWork.closings.let { before ->
        work()
        MoveWork.closings - before
    }

    @Test
    fun aClosingThatFailsIsTriedOnce() {
        val box = Solids.box(Vec3(3.0, 2.0, 1.0), "box").orThrow()
        assertEquals(WAYS, closings { assertNull(Heals.closedOver(box, setOf(FaceName("box.top")), Tolerance.DEFAULT)) })
    }

    /** A plate whose low flat, the fillet here, ends at a small riser under a slope that would meet the flat halfway along. */
    private fun step(): Body {
        val outline = listOf(Vec2(0.0, 0.0), Vec2(20.0, 0.0), Vec2(20.0, 2.0), Vec2(10.0, 2.0), Vec2(10.0, 3.0), Vec2(0.0, 5.0))
        return Solids.extrude(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 4.0, "step").orThrow()
    }

    @Test
    fun anEndThatStaysIsClosedOverOnce() {
        val step = step()
        val named = mapOf(FaceName("step.side2") to FaceName("f"), FaceName("step.side3") to FaceName("f.low"))
        val made = step.renamed { named[it] ?: it }
        val once = closings { Heals.closedOver(made, setOf(FaceName("f.low")), Tolerance.DEFAULT) }
        val (floor, riser) = listOf("step.side2", "step.side3").map { checkNotNull(step.faceNamed(FaceName(it))).edges }
        val picked = floor.filter(riser::contains)
        val ends = MadeUpEnds(step, picked, radius = 1.0, "f", Tolerance.DEFAULT)
        assertEquals(once, closings { assertSame(made, ends.off(made)) })
    }

    private companion object {
        /** The faces round the top as they are, and closed along either pair of its edges. */
        const val WAYS = 3L
    }
}
