package dittocad.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.time.Duration

/**
 * Every interface test's run: Compose's own, with no time limit of its own. A test passes or fails on what it sees,
 * never on how long it took; one that hangs is stopped by the build's guard against hung tests, which fails it loudly.
 */
@OptIn(ExperimentalTestApi::class)
internal fun uiTest(block: suspend ComposeUiTest.() -> Unit) = runComposeUiTest(testTimeout = Duration.INFINITE, block = block)

/** [uiTest] on Compose's first test run, whose effects run as they are launched: with no time limit of its own either. */
@OptIn(ExperimentalTestApi::class)
internal fun uiTestV1(block: suspend ComposeUiTest.() -> Unit) =
    androidx.compose.ui.test.runComposeUiTest(testTimeout = Duration.INFINITE, block = block)

/**
 * The GPU's drawing of the model for a test that looks at the model's pixels: each frame drawn on the test's thread, so
 * what is captured shows the model as it is. A viewport given no drawing draws nothing of the model.
 */
internal fun testModelDrawing(): ModelDrawing {
    // Fails where there is no GPU to draw with, naming the driver to install: never skipped.
    requireGpu()
    val gpu = dittocad.render.ReadbackImage()
    return ModelDrawing { canvas, frame, _ -> gpu.draw(canvas, frame) }
}

/**
 * Types [distance] as the depth of the extrusion made last, which starts at 0, as its field or its
 * arrow sets it.
 */
internal fun Session.typeDepth(distance: String = "10 mm") {
    val made = part.features.last { it.definition is dittocad.model.document.ExtrudeFeature }
    dragTo(made.id, listOf(Change(Target.Size(SizeField.DISTANCE), distance)))
}

/** [text] as the window draws a value in it ([valueText]): what a test finds on the screen for "10 mm". */
internal fun drawn(text: String): String = valueText(text).text

/** What is called [name] by its words, or by its description where a narrow row shows its icon alone. */
internal fun called(name: String): androidx.compose.ui.test.SemanticsMatcher =
    androidx.compose.ui.test.hasText(name) or androidx.compose.ui.test.hasContentDescription(name)
