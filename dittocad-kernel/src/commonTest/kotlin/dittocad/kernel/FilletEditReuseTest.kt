package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A plate with a hole through it and a block standing against it, the block's top rounded all round, as a hole's size
 * is dragged: every step builds the plate, the hole and the fillets anew, and the fillets meet the same surfaces as at
 * the step before, all but the hole's. Those surfaces' intersections, and what their curves add to the faces' areas,
 * are worked out once and given again, where each step worked them all out afresh.
 */
class FilletEditReuseTest {
    @Test
    fun aSecondStepOfADragWorksOutOnlyWhatTheHoleChanged() {
        val first = work { filleted(HOLE) }
        val second = work { filleted(HOLE + STEP) }
        assertTrue(first.meetings > 0 && first.points > 0, "the first step works its intersections out: $first")
        assertTrue(second.meetings * 4 <= first.meetings, "intersections worked out again: $second after $first")
        assertTrue(second.points * 2 <= first.points, "curve points found again: $second after $first")
        assertEquals(filleted(HOLE).properties.volume, filleted(HOLE).properties.volume, "the same step comes out the same")
    }

    private data class Work(val meetings: Long, val points: Long)

    private fun work(step: () -> Body): Work {
        val meetings = TracingWork.meetings
        val points = TracingWork.curvePoints
        step()
        return Work(TracingWork.meetings - meetings, TracingWork.curvePoints - points)
    }

    private fun filleted(hole: Double): Body {
        val plate = Solids.box(Vec3(109.0, 40.0, 73.0), "plate").orThrow()
        val cutter = Solids.cylinder(hole, 42.0, "hole", Frame(Vec3(40.0, -1.0, 40.0), Vec3.Z, Vec3.X)).orThrow()
        val block = Solids.box(Vec3(40.0, 40.0, 29.0), "block", Frame(Vec3(108.5, -6.5, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val body = Booleans.union(Booleans.subtract(plate, cutter).orThrow(), block).orThrow()
        val top = body.faces.single { it.name.value == "block.top" }
        return Blends.fillet(body, top.edges, RADIUS, "f").orThrow()
    }

    private companion object {
        const val RADIUS = 2.0
        const val HOLE = 11.25
        const val STEP = 0.5
    }
}
