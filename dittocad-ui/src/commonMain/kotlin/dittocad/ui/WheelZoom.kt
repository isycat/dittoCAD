package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.lookingAt
import kotlin.math.exp

/**
 * The wheel's steps of [session]'s view: each zooms towards what is under the pointer and has the view look at what is
 * then at its middle. A step casts the pointer's ray and the ray through the middle of the zoomed view, two rays however
 * large the model: the middle of the view before the step is the one the step before found, kept with the camera it
 * found it for, never looked for again while the camera, what is shown and where it stands are as they were.
 */
internal class WheelZoom(private val session: Session) {
    // The view's centre the last step found, and what it found it for.
    private class Centred(val camera: Camera, val picking: Picking, val size: Pair<Int, Int>, val frame: Transform, val centre: Vec3?)

    private var centred: Centred? = null

    /** The camera [aim]'s view is zoomed to by [wheel] notches and a touchpad [pinched] so far, with the pointer at [at]. */
    fun step(aim: Aim, wheel: Float, pinched: Float, at: Offset): Camera {
        val frame = session.viewFrame()
        val known = centred?.takeIf { it.camera == aim.camera && it.picking === aim.picking && it.size == aim.size && it.frame == frame }
        // Towards what is under the pointer, as far as it truly is: the same view zooms the same however it came there.
        val under = session.viewPointAt(aim, at) { if (known != null) known.centre else session.viewCentre(aim) }
        val factor = exp(wheel * RATE + pinched)
        val zoomed = aim.camera.zoomed(factor, at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second, under)
        // Zoomed and looking at what is at the middle then, as one change of the camera, not two. Looking at it keeps the
        // view as it is, so what is at the middle is what the next step finds there.
        val centre = session.viewCentre(Aim(aim.scene, aim.picking, zoomed, aim.size, aim.snap, aim.snaps))
        val camera = centre?.let(zoomed::lookingAt) ?: zoomed
        centred = Centred(camera, aim.picking, aim.size, frame, centre)
        return camera
    }

    companion object {
        /** How far a notch zooms: the view's distance is multiplied by e to this a notch. */
        const val RATE = 0.12
    }
}
