package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import dittocad.viewport.ModelFrame
import org.jetbrains.skia.Canvas
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Show FPS: the frame rate counted as the screen gets it, at the viewport's top left, switched by its command and kept. */
@OptIn(ExperimentalTestApi::class)
class FrameRateTest {
    /** Frames every [step] nanoseconds from [from], [count] of them, each taking [took]. */
    private fun FrameRate.frames(count: Int, step: Long, took: Long, from: Long = START) = repeat(count) {
        record(from + it * step, took)
    }

    @Test
    fun framesInTheLastHalfSecondAreCountedWithTheirSmoothedDrawingTime() {
        val rate = FrameRate("Shared").apply { shown = true }
        rate.frames(61, SIXTIETH, 2_000_000L)
        assertEquals(FrameRate.Readout(60, 20, "Shared"), rate.readout.value, "sixty frames a second, each 2 ms")
        assertEquals("60 FPS · 2.0 ms · Shared", rate.readout.value?.text)
    }

    @Test
    fun picturesTheWindowShowsAreCountedWithTheWindowsAndTheGpusTimeAFrame() {
        val rate = FrameRate("Shared").apply { shown = true }
        val step = 1_000_000_000L / 240
        // The window's thread works 3 ms a frame; the GPU is not heard from at first, then takes 1.5 ms a picture.
        repeat(121) { rate.shown(START + it * step, it * 3_000_000L) }
        assertEquals("240 FPS · window 3.0 ms · GPU – ms · Shared", rate.readout.value?.text, "no GPU time told yet")
        repeat(30) { rate.gpu(1_500_000L) }
        repeat(121) { rate.shown(START + (121 + it) * step, (121 + it) * 3_000_000L) }
        assertEquals("240 FPS · window 3.0 ms · GPU 1.5 ms · Shared", rate.readout.value?.text)
    }

    @Test
    fun theReadoutChangesAtMostFourTimesASecond() {
        val rate = FrameRate("Shared").apply { shown = true }
        val readouts = mutableSetOf<FrameRate.Readout>()
        repeat(SIXTY) {
            rate.record(START + it * SIXTIETH, 1_000_000L + it * 100_000L)
            readouts += checkNotNull(rate.readout.value)
        }
        assertTrue(readouts.size <= 4 + 1, "a second of frames gave ${readouts.size} readouts")
    }

    @Test
    fun nothingIsCountedWhileItIsNotShown() {
        val rate = FrameRate("Shared")
        rate.frames(SIXTY, SIXTIETH, 1_000_000L)
        assertNull(rate.readout.value, "no frame counted while hidden")
    }

    @Test
    fun itShowsAtTheTopLeftAndItsCommandHidesItAndIsKept() = uiTest {
        val preferences = RunPreferences()
        val surface = CountedSurface()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences, modelDrawing = surface)
        assertTrue(workspace.viewing.fps, "shown at first, as ditto3D's")
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertTrue(surface.frameRate.shown, "counted while shown")
        surface.frameRate.frames(31, SIXTIETH * 2, 4_500_000L)
        waitForIdle()
        onNodeWithTag(FPS_READOUT).assertTextEquals("30 FPS · 4.5 ms · Test")
        val at = onNodeWithTag(FPS_READOUT).fetchSemanticsNode().boundsInRoot
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val panel = onNodeWithTag("$PANEL:${Panel.ELEMENTS.title}").fetchSemanticsNode().boundsInRoot
        assertTrue(at.top - root.top < root.height / 4, "at the top: $at in $root")
        // Beside the left edge's panels, as ditto3D's stands beside its own: not under them, nor out past the foot's status.
        assertTrue(at.left > panel.right && at.left - panel.right < BESIDE, "just past the elements panel at ${panel.right}: $at")

        assertTrue(workspace.runCommand(ViewCommands.FPS), "the command, as Ctrl+Space finds it")
        waitForIdle()
        onNodeWithTag(FPS_READOUT).assertDoesNotExist()
        assertFalse(surface.frameRate.shown, "not counted while hidden")
        assertFalse(Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences).viewing.fps, "kept between runs")
    }

    /** A surface that draws nothing and counts the frames the test gives it. */
    private class CountedSurface : ModelSurface {
        override val frameRate = FrameRate("Test")

        override fun draw(canvas: Canvas, frame: ModelFrame, ready: () -> Unit) = Unit

        @Composable
        override fun Host(modifier: Modifier) = Unit
    }

    private companion object {
        const val START = 10_000_000_000L
        const val SIXTIETH = 1_000_000_000L / 60
        const val SIXTY = 60

        /** How far past the panel's edge the readout stands at most, in pixels at the tests' density. */
        const val BESIDE = 40f
    }
}
