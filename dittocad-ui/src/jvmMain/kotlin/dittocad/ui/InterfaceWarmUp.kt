package dittocad.ui

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import dittocad.model.evaluation.makerOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext

/** The size the warm-up composes the window at, in pixels: the app's first window size. */
private const val WARM_WIDTH = 1440
private const val WARM_HEIGHT = 900

/** Frames composed for each pick: the panels follow a pick a frame later, and the action bar a frame after that. */
private const val FRAMES_EACH = 4
private const val FRAME_NANOS = 16_000_000L

/**
 * Composes the window's content for the sample model, off the window's thread and never shown, with a face picked, the
 * feature that made it, and nothing: the first face a user clicks then builds no inspector, sizes or action bar cold. The
 * stall watch on the owner's PC found a first click spending 204 ms on the window's thread, a third of it loading the
 * inspector's classes and the rest composing and laying out its text for the first time (2026-11-18). The work runs on a
 * thread of its own at the least priority, and so does everything its scene is told of the model's state: changes the
 * window's thread applies are passed on to the scene there, never worked through by the window's thread on the scene's
 * layout (report 631). [done] is called on it once the
 * warm-up has run.
 */
fun warmInterface(done: () -> Unit = {}) {
    val thread = Executors.newSingleThreadExecutor { work ->
        Thread(work, WARM_THREAD).apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }
    thread.execute {
        warmInterfaceNow(thread.asCoroutineDispatcher())
        // The scene is closed and told nothing more; what it was told before still runs here, then the thread ends.
        thread.shutdown()
        done()
    }
}

/** [warmInterface]'s work, on the calling thread; its scene's own work dispatched by [context], to that same thread. */
internal fun warmInterfaceNow(context: CoroutineContext = Dispatchers.Unconfined) {
    val session = Session(SampleModel.document(), SampleModel.TITLE)
    val workspace = Workspace(session)
    val scene = ImageComposeScene(WARM_WIDTH, WARM_HEIGHT, Density(1f), coroutineContext = context) { App(workspace) }
    try {
        val face = session.scene.faces.first()
        val picks = listOf(Selection.Faces(listOf(face)), Selection.Feature(makerOf(face.face.name)), Selection.Empty)
        var time = 0L
        picks.forEach { pick ->
            session.view.select(pick)
            repeat(FRAMES_EACH) {
                time += FRAME_NANOS
                scene.render(time)
            }
        }
    } finally {
        scene.close()
    }
}

/** The warm-up's thread's name. */
internal const val WARM_THREAD = "interface warm-up"
