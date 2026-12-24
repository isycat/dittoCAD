package dittocad.kernel

import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.facesMeasured
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.withLoops
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A solid made again of another's faces on the loops they had, as each try at closing a gap in it is, takes what those
 * faces measured. Counted, never timed.
 */
class FacesMeasuredOnceTest {
    @Test
    fun aFaceMadeAgainOnItsLoopsIsNotMeasuredAgain() {
        val solid = cylinder(5.0, 10.0)
        val again = List(3) { Body(solid.faces.map { it.withLoops(it.loops) }) }
        val before = facesMeasured
        val volumes = again.map { MassProperties.of(it).volume }
        assertEquals(solid.faces.size.toLong(), facesMeasured - before, "each face measured once for the three solids")
        assertEquals(1, volumes.distinct().size)
        assertEquals(volumes.first(), MassProperties.of(solid).volume)
    }
}
