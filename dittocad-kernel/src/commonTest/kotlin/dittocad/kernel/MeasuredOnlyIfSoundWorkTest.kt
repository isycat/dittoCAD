package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MeasureWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A try with a fault is turned down for that: its faces are measured for their volume only where nothing else is wrong. */
class MeasuredOnlyIfSoundWorkTest {
    private val stock = Solids.box(Vec3(9.0, 9.0, 9.0), "stock").orThrow()

    /** A round bar drilled across, or one with a face missing: made anew each time, as a face keeps what it measured. */
    private fun bar(open: Boolean): Body {
        val drill = Solids.cylinder(1.0, 9.0, "drill", Frame(Vec3(0.0, -4.0, 1.5), Vec3.Z, Vec3.X)).orThrow()
        val drilled = Booleans.subtract(Solids.cylinder(2.0, 3.0, "bar").orThrow(), drill).orThrow()
        return if (open) Body(drilled.faces.drop(1)) else drilled
    }

    private fun measured(work: () -> Unit): Long = MeasureWork.pieces.let { before ->
        work()
        MeasureWork.pieces - before
    }

    @Test
    fun aTryWithAFaultIsNotMeasured() {
        assertEquals(0L, measured { assertFalse(BodyCheck.wholeSince(bar(open = true), listOf(stock), Tolerance.DEFAULT)) })
        assertTrue(measured { assertTrue(BodyCheck.wholeSince(bar(open = false), listOf(stock), Tolerance.DEFAULT)) } > 0L)
    }
}
