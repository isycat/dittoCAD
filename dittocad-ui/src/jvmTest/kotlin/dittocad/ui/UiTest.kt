package dittocad.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.time.Duration.Companion.minutes

/**
 * Every interface test's run: Compose's own, with a time limit that a busy machine doesn't break. Compose gives a test
 * 60 s; alone the slowest take a few seconds, but beside several checks at once one took 53 s and another ran out. A
 * test that hangs still fails, after [UI_TEST_TIME_LIMIT], and the build's per-test limit still names any that are slow.
 */
@OptIn(ExperimentalTestApi::class)
internal fun uiTest(block: suspend ComposeUiTest.() -> Unit) = runComposeUiTest(testTimeout = UI_TEST_TIME_LIMIT, block = block)

/** How long one interface test may take before it counts as hung. */
internal val UI_TEST_TIME_LIMIT = 5.minutes

/**
 * The GPU's drawing of the model for a test that looks at the model's pixels: each frame drawn on the test's thread, so
 * what is captured shows the model as it is. A viewport given no drawing draws nothing of the model.
 */
internal fun testModelDrawing(): ModelDrawing {
    // Skipped where there is no GPU to draw with, rather than taking the test run down with it.
    assumeGpu()
    val gpu = dittocad.render.ReadbackImage()
    return ModelDrawing { canvas, frame, _ -> gpu.draw(canvas, frame) }
}

/**
 * Types [distance] as the depth of the extrusion made last, which starts at 0 (owner, 2026-11-20), as its field or its
 * arrow sets it.
 */
internal fun Session.typeDepth(distance: String = "10 mm") {
    val made = part.features.last { it.definition is dittocad.model.document.ExtrudeFeature }
    dragTo(made.id, listOf(Change(Target.Size(SizeField.DISTANCE), distance)))
}
