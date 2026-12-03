package dittocad.render

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import dittocad.kernel.math.Vec3
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * kool draws inside a Compose app and never sends Compose's global snapshot changes on from its own thread: sent there,
 * they reached the app's layout off the window's thread, and the frame being presented failed ("Detected multithreaded
 * access to SnapshotStateObserver", in the window check's log at every run).
 */
class SnapshotThreadTest {
    @Test
    fun koolsFramesSendNoSnapshotChangesOn() {
        val view = OffscreenView()
        val sentOn = Collections.synchronizedList(mutableListOf<String>())
        val observer = Snapshot.registerApplyObserver { _, _ -> sentOn += Thread.currentThread().name }
        try {
            val state = mutableIntStateOf(0)
            val frame = ModelFrame(
                Scene(emptyList()),
                emptyList(),
                Look(listOf(null), Rgb(1, 1, 1), 1.0),
                Framing(Camera(Vec3(0.0, 0.0, 0.0), DISTANCE, 0.0, 0.0), SIZE, SIZE),
                Backdrop(BACKGROUND, null),
                emptyList(),
            )
            repeat(FRAMES) { i ->
                // A state of the app written as the window writes one, outside any snapshot of its own.
                state.intValue = i
                view.drawOnly(frame)
            }
        } finally {
            observer.dispose()
        }
        assertEquals(emptyList(), sentOn.filter { it == "kool" }, "snapshot changes sent on from kool's thread")
    }

    private companion object {
        const val FRAMES = 5
        const val SIZE = 32
        const val DISTANCE = 10.0
    }
}
