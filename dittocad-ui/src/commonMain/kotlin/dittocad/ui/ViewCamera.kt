package dittocad.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import dittocad.kernel.math.Transform
import dittocad.viewport.Camera
import dittocad.viewport.drawnFrom

/**
 * A view's one camera, in the world's frame, its yaw and pitch about the world's vertical: what the view cube shows and
 * the grid lies by. No frame the model is drawn in is kept in it, so none can turn it; the camera the model is drawn
 * with is carried from it into the frame [drawnFrame] gives, each time it is read.
 */
internal class ViewCamera(start: Camera, drawnFrame: () -> Transform) {
    private val worldNow = mutableStateOf(start)

    /** The camera in the world's frame. */
    val world: Camera get() = worldNow.value

    // The camera as the model is drawn from the frame it is drawn in, kept for the world's camera and that frame.
    private var kept: Triple<Camera, Transform, Camera>? = null

    // The frame the model is drawn in, read so only its change, not every edit of the document, reaches a reader.
    private val drawnIn by derivedStateOf(drawnFrame)

    /**
     * The camera in the frame the model is drawn in: [world] carried there. Set, it is carried back into the world's
     * frame, its turn dropped.
     */
    var drawn: Camera
        get() {
            val world = worldNow.value
            val frame = drawnIn
            kept?.let { (from, at, camera) -> if (from === world && at == frame) return camera }
            return world.drawnFrom(frame).also { kept = Triple(world, frame, it) }
        }
        set(value) {
            val frame = drawnIn
            // The target read and set unchanged is the world's it came from, never carried there and back.
            val same = kept?.takeIf { (_, at, camera) -> at == frame && camera.target == value.target }?.first?.target
            worldIs(value.copy(target = same ?: frame.point(value.target), turn = Transform.IDENTITY))
        }

    /** How many times the camera has changed: once a frame at most while the pointer drags, however fast it reports. */
    var changes = 0L
        private set

    /**
     * The world's camera changed by [change]. A view made while a window composes sets its camera so, never reading the
     * drawn frame's derived state made in that same composition: read there as it is made, it has the window compose
     * again each frame, a new view each time (LinkMarkTest, 2026-11-26).
     */
    fun changed(change: (Camera) -> Camera) = worldIs(change(worldNow.value))

    private fun worldIs(world: Camera) {
        if (world != worldNow.value) changes++
        worldNow.value = world
    }
}
