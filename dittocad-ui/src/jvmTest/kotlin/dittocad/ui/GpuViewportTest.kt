package dittocad.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import dittocad.render.ReadbackImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Where the GPU draws the model, the viewport orders and paints nothing: turning the view and picking a face draw the
 * model again without ordering it or uploading a mesh, and a click still picks the face under it, on the CPU. What is
 * shown counts as drawn at once, so the heads-up never says the model is being arranged.
 */
@OptIn(ExperimentalTestApi::class)
class GpuViewportTest {
    /** Ordering counted and never done: none is asked for while the GPU draws. */
    private class Counted : Evaluations {
        var asked = 0

        override fun <T : Any> run(work: () -> T, done: (T) -> Unit) {
            asked++
        }
    }

    @Test
    fun theGpuDrawsTheModelAndNothingIsOrdered() {
        assumeGpu()
        drawsTheModelAndOrdersNothing()
    }

    private fun drawsTheModelAndOrdersNothing() = runComposeUiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val ordering = Counted()
        val gpu = ReadbackImage()
        // Drawn on the test's thread, so each frame shows the model at once.
        val drawing = ModelDrawing { canvas, frame, _ -> gpu.draw(canvas, frame) }
        setContent {
            CompositionLocalProvider(LocalOrdering provides ordering, LocalModelDrawing provides drawing) {
                Viewport(session, menu = {}, opens = { _, _ -> }, modifier = Modifier.size(640.dp, 480.dp))
            }
        }
        waitForIdle()
        val first = onRoot().captureToImage().toPixelMap()
        val background = first[0, 0]
        val covered = (0 until first.width).sumOf { x -> (0 until first.height).count { y -> first[x, y] != background } }
        assertTrue(covered > MODEL_PIXELS, "the model covers $covered pixels")
        val uploads = gpu.uploads
        assertTrue(uploads > 0, "the model's bodies are uploaded")
        assertEquals(session.view.shown, session.view.painting, "what is shown counts as drawn: nothing says it is being arranged")

        val frames = gpu.frames
        session.view.camera = session.view.camera.orbited(TURN, 0.0)
        waitForIdle()
        assertTrue(gpu.frames > frames, "the turned view is drawn again")

        onNodeWithContentDescription("model view").performMouseInput { click(center) }
        waitForIdle()
        assertIs<Selection.Faces>(session.view.selection, "a click on the model picks the face under it")
        assertEquals(uploads, gpu.uploads, "turning and picking upload no mesh")
        assertEquals(0, ordering.asked, "nothing is ordered for painting")
    }

    private companion object {
        const val MODEL_PIXELS = 20_000
        const val TURN = 0.2
    }
}
