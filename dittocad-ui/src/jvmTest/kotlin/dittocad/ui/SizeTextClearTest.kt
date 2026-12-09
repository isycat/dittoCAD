package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.viewport.Annotation
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Sizes on the model: no line is drawn through any text, and a value that follows a parameter is marked linked. */
@OptIn(ExperimentalTestApi::class)
class SizeTextClearTest {
    @Test
    fun noLineIsDrawnThroughText() = uiTest {
        val camera = Session(SampleModel.document(), SampleModel.TITLE).view.camera
        val (width, height) = 400 to 300
        // A long size drawn on its geometry, and a note of blank text standing on its line: the line stops at the note.
        val from = Vec3(0.0, 0.0, 20.0)
        val to = Vec3(70.0, 0.0, 20.0)
        val middle = (from + to) * 0.5
        val blank = "            "
        // The size's own text is dragged along its line, off the note, so the gap there is the note's alone: its text in
        // the middle, outlined since 6d824a9, filled the space between its letters at the note's middle.
        val label = from + (to - from) * 0.8
        val annotations = listOf(Annotation.Span(from, to, null, "70", label = label), Annotation.Note(middle, blank, fixed = true))
        setContent {
            MaterialTheme {
                Box(Modifier.size(width.dp, height.dp).testTag("sizes")) { Dimensions(annotations, camera, width, height) }
            }
        }
        waitForIdle()
        val pixels = onNodeWithTag("sizes").captureToImage().toPixelMap()
        val scale = pixels.width / width.toFloat()
        val at = assertNotNull(camera.project(middle, width, height)).pixel
        val (x, y) = (at.x * scale).toInt() to (at.y * scale).toInt()
        // At most the faint halo text keeps round it, never the line's colour.
        val under = pixels[x, y]
        assertTrue(under.alpha < 0.5f, "no line under the note's text: $under")
        val beside = assertNotNull(camera.project(from + (to - from) * 0.1, width, height)).pixel
        assertTrue(pixels[(beside.x * scale).toInt(), (beside.y * scale).toInt()].alpha > 0.5f, "the line is drawn away from it")
    }

    @Test
    fun aValueThatFollowsAParameterIsMarkedLinkedAndAPlainOneIsNot() = uiTest {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        sample.view.select(Selection.Feature(FeatureId("F1")))
        waitForIdle()
        val distance = "$DRIVEN_SIZE:${SizeField.DISTANCE.label}"
        val width = "$DRIVEN_SIZE:${SizeField.WIDTH.label}"
        onNode(hasTestTag(SIZE_LINK) and hasAnyAncestor(hasTestTag(distance)), useUnmergedTree = true).assertExists()
        onNode(hasTestTag(SIZE_LINK) and hasAnyAncestor(hasTestTag(width)), useUnmergedTree = true).assertDoesNotExist()
    }
}
