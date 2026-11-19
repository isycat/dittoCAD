package dittocad.ui

import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A face's arrow is drawn as a thing of one length in the model would be (owner, 2026-11-19): its full length seen
 * square on, shorter as it turns towards or away from the eye, never the same length whatever way it points.
 */
class HandleForeshorteningTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)

    private fun lengthAlong(direction: Vec3): Float {
        val camera = session.view.camera
        val at = session.scene.bodies.first().body.bounds.let { (it.min + it.max) * 0.5 }
        val handle = Handle(HandleName.DISTANCE, at, direction.normalized(), 0.0, Moves.Not(""))
        return assertNotNull(seenLengthOf(handle, Seen(camera, WIDTH, HEIGHT), LENGTH))
    }

    @Test
    fun anArrowSquareOnIsFullLengthAndOneTurnedToTheEyeIsShorter() {
        val camera = session.view.camera
        val across = lengthAlong(camera.right)
        assertTrue(abs(across - LENGTH) < LENGTH * 0.05f, "square on: $across of $LENGTH")
        // Half way between across the screen and straight at the eye: about cos 45° of it.
        val turned = lengthAlong(camera.right + camera.facing)
        assertTrue(abs(turned - LENGTH / sqrt(2f)) < LENGTH * 0.1f, "turned 45° to the eye: $turned of $LENGTH")
        val nearlyEndOn = lengthAlong(camera.right * 0.1 + camera.facing)
        assertTrue(nearlyEndOn < LENGTH * 0.2f, "nearly end on: $nearlyEndOn of $LENGTH")
    }

    private companion object {
        const val WIDTH = 1200
        const val HEIGHT = 800
        const val LENGTH = 100f
    }
}
