package dittocad.ui

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import dittocad.model.evaluation.makerOf
import kotlinx.coroutines.Dispatchers

/** The size the warm-up composes the window at, in pixels: the app's first window size. */
private const val WARM_WIDTH = 1440
private const val WARM_HEIGHT = 900

/** Frames composed for each pick: the panels follow a pick a frame later, and the action bar a frame after that. */
private const val FRAMES_EACH = 4
private const val FRAME_NANOS = 16_000_000L

/**
 * Composes the window's content for the sample model, never shown, with a face picked, the feature that made it, and
 * nothing: the first face a user clicks then builds no inspector, sizes or action bar cold. The stall watch on the
 * owner's PC found a first click spending 204 ms on the window's thread, a third of it loading the inspector's classes
 * and the rest composing and laying out its text for the first time (2026-11-18).
 *
 * It runs on the window's thread, a frame of it at a time with [between] waiting between them, so the window's own
 * frames go on: Compose hands a scene's layout callbacks to the window's thread whatever thread draws the scene, and a
 * scene drawn on a thread of its own had its layout changed by both at once and failed ("LayoutNode not found in
 * RectList"). It stops where [stop] says the user has begun, and it never fails what the user does: a failure of its
 * own goes to the error log and ends it.
 */
suspend fun warmInterface(stop: () -> Boolean = { false }, between: suspend () -> Unit) {
    runCatching {
        WarmUp().use { warm ->
            while (!stop() && warm.next()) between()
        }
    }.onFailure { failed ->
        if (failed is kotlinx.coroutines.CancellationException) throw failed
        System.err.println("The interface warm-up stopped: ${failed.stackTraceToString()}")
    }
}

/** [warmInterface]'s work, all at once, on the calling thread. */
internal fun warmInterfaceNow() {
    WarmUp().use { warm -> while (warm.next()) Unit }
}

/** The warm-up's scene and the picks it frames in turn, a frame each [next]. */
private class WarmUp : AutoCloseable {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)
    private val scene = ImageComposeScene(WARM_WIDTH, WARM_HEIGHT, Density(1f), coroutineContext = Dispatchers.Unconfined) {
        App(Workspace(session))
    }
    private val face = session.scene.faces.first()
    private val picks = listOf(Selection.Faces(listOf(face)), Selection.Feature(makerOf(face.face.name)), Selection.Empty)
    private var frame = 0
    private var time = 0L

    /** Draws the next frame, picking the next pick at the first of its frames; false once all are drawn. */
    fun next(): Boolean {
        val pick = picks.getOrNull(frame / FRAMES_EACH) ?: return false
        if (frame % FRAMES_EACH == 0) session.view.select(pick)
        time += FRAME_NANOS
        scene.render(time)
        frame++
        return true
    }

    override fun close() = scene.close()
}
