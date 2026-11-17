package dittocad.kernel

import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.facesMeasured
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.facingIn
import dittocad.kernel.topology.facingOut
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A file's shell read facing the wrong way is turned by a ray from one of its faces, never by integrating the volume it
 * bounds: on a cup of fitted surfaces that integral was five seconds of a five second read. Counted, never timed.
 */
class ShellFacingTest {
    private fun turned(faces: List<Face>) = faces.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name) }

    @Test
    fun aShellFacingInIsTurnedOutWithNoVolumeWorkedOut() {
        val solid = cylinder(5.0, 10.0)
        val inward = turned(solid.faces)
        val before = facesMeasured
        val out = facingOut(inward)
        assertEquals(before, facesMeasured, "no face's volume integral worked out")
        assertTrue(MassProperties.of(Body(out)).volume > 0.0, "turned to face out")
        assertTrue(facingOut(solid.faces) === solid.faces, "a shell facing out is left as it is")
    }

    @Test
    fun aVoidsShellIsTurnedToFaceIntoTheVoid() {
        val solid = box(4.0, 4.0, 4.0)
        assertTrue(MassProperties.of(Body(facingIn(solid.faces))).volume < 0.0, "facing into what it bounds")
        val inward = turned(solid.faces)
        assertTrue(facingIn(inward) === inward, "already facing into the void")
    }
}
