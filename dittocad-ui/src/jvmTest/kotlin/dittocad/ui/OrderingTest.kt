package dittocad.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The scene is ordered for painting where the platform orders it: a pick that adds a cut's tool to the scene never
 * orders it on the UI thread, and the view paints the last scene ordered until the new one is.
 */
@OptIn(ExperimentalTestApi::class)
class OrderingTest {
    /** Ordering held back until [deliver], as a thread of its own would be. */
    private class Held : Evaluations {
        val waiting = mutableListOf<() -> Unit>()

        override fun <T : Any> run(work: () -> T, done: (T) -> Unit) {
            waiting += { done(work()) }
        }

        fun deliver() = waiting.toList().also { waiting.clear() }.forEach { it() }
    }

    @Test
    fun aCutPickedIsPaintedWithItsToolOnceItsSceneIsOrderedAndTheLastSceneMeanwhile() = runComposeUiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val held = Held()
        setContent {
            CompositionLocalProvider(LocalOrdering provides held) {
                Viewport(session, menu = {}, opens = { _, _ -> }, modifier = Modifier.size(640.dp, 480.dp))
            }
        }
        waitForIdle()
        assertEquals(1, held.waiting.size, "the first scene waits to be ordered")
        held.deliver()
        waitForIdle()
        val before = onRoot().captureToImage().toPixelMap()
        session.view.select(Selection.Feature(FeatureId("F3")))
        waitForIdle()
        assertEquals(1, held.waiting.size, "the scene with the cut's tool waits to be ordered, off the UI thread")
        val meanwhile = onRoot().captureToImage().toPixelMap()
        held.deliver()
        waitForIdle()
        val after = onRoot().captureToImage().toPixelMap()
        fun differing(a: androidx.compose.ui.graphics.PixelMap, b: androidx.compose.ui.graphics.PixelMap) =
            (0 until a.width).sumOf { x -> (0 until a.height).count { y -> a[x, y] != b[x, y] } }
        assertTrue(differing(before, meanwhile) > 0, "meanwhile the last scene is painted, with the cut picked")
        assertTrue(differing(meanwhile, after) > TOOL_PIXELS, "then the tool shows: ${differing(meanwhile, after)} pixels")
    }

    private companion object {
        const val TOOL_PIXELS = 200
    }
}
