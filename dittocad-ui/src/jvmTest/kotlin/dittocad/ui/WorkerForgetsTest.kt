package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.knotsKeptLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A worker's thread lives as long as the app, idle between pieces of work: it keeps nothing of a piece after, where the
 * curves a collision search's worker traced were held through the buggy's rest, over a gigabyte.
 */
class WorkerForgetsTest {
    @Test
    fun aWorkersThreadKeepsNoKnotOfWorkDone() {
        val started = Started<Long>(aside = true)
        started.start(0) {
            val upright = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3.Z), 5.0)
            intersect(upright, Cylinder(Frame.fromZ(Vec3(0.0, 1.0, 0.0), Vec3.X), 3.0), Tolerance.DEFAULT)
            knotsKeptLately()
        }
        assertTrue(started.next().second > 0L, "the traced curves are kept while the work goes on")
        started.start(0) { knotsKeptLately() }
        assertEquals(0L, started.next().second)
    }
}
