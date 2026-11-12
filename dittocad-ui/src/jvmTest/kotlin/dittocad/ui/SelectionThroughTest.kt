package dittocad.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The selection seen through what is in front of it: striped where it is hidden, by other volumes or by its own near
 * side, and nowhere it is seen, where the model's own shading with the selection's tint shows it.
 */
@OptIn(ExperimentalTestApi::class)
class SelectionThroughTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)

    /** How many pixels of the viewport showing [selection] change when the selection is shown through. */
    private fun ComposeUiTest.changedBySeeingThrough(selection: Selection, of: Session = sample): Int {
        of.view.select(selection)
        of.view.selectionThrough = false
        val drawing = testModelDrawing()
        setContent {
            CompositionLocalProvider(LocalModelDrawing provides drawing) {
                Viewport(of, menu = {}, opens = { _, _ -> }, modifier = Modifier.size(WIDTH.dp, HEIGHT.dp))
            }
        }
        waitForIdle()
        val plain = onRoot().captureToImage().toPixelMap()
        of.view.selectionThrough = true
        waitForIdle()
        return differing(plain, onRoot().captureToImage().toPixelMap())
    }

    private fun differing(a: PixelMap, b: PixelMap): Int = (0 until a.width).sumOf { x ->
        (0 until a.height).count { y ->
            val (one, other) = a[x, y] to b[x, y]
            abs(one.red - other.red) + abs(one.green - other.green) + abs(one.blue - other.blue) > ALIKE
        }
    }

    @Test
    fun aVolumeSelectedWholeIsNeverStripedWhereItIsSeen() = uiTest {
        val changed = changedBySeeingThrough(Selection.Feature(FeatureId(BLOCK)))
        assertTrue(changed < BEHIND_THE_HOLE, "the block is striped only where the hole's far wall hides it: $changed pixels changed")
    }

    @Test
    fun aCylinderAddedSelectedWholeIsNotStripedUnderItsOwnSeeThroughTool() = uiTest {
        val (part, boss) = sample.part.adding(
            "boss",
            ExtrudeFeature(
                ProfileDefinition.Circle("6 mm"),
                "10 mm",
                origin = listOf("20 mm", "20 mm", "20 mm"),
                operation = Operation.Add(),
            ),
        )
        val bossed = Session(part, "bossed")
        assertTrue(bossed.evaluation.problems.isEmpty(), "${bossed.evaluation.problems}")
        val selected = Selection.Feature(boss)
        bossed.view.select(selected)
        assertTrue(bossed.view.drawing.tools.isNotEmpty(), "its tool is drawn see-through over it")
        val changed = changedBySeeingThrough(selected, bossed)
        assertTrue(changed < IN_VIEW, "the cylinder, all in view, is not striped under its own tool: $changed pixels changed")
    }

    @Test
    fun aFaceTurnedAwayIsStripedWhereItIsHidden() = uiTest {
        val underside = sample.view.shown.bodies.first { it.id == PLATE }.mesh.faces.first { face -> face.normals.all { it.z < DOWN } }
        val bottom = FaceKey(PLATE, underside.face)
        val changed = changedBySeeingThrough(Selection.Faces(listOf(bottom)))
        assertTrue(changed > STRIPED, "the plate's underside shows striped through the plate: $changed pixels changed")
    }

    private companion object {
        const val WIDTH = 640
        const val HEIGHT = 480
        const val PLATE = "F1"
        const val BLOCK = "F2"
        const val ALIKE = 0.02f
        const val DOWN = -0.99

        // Through the hole the cut's far wall hides a sliver of the block, a few hundred pixels; striped all over, it
        // changed some 24000.
        const val BEHIND_THE_HOLE = 1000

        // Nothing hides a cylinder standing on the plate: none changes, where under its tool some 1100 were striped.
        const val IN_VIEW = 50
        const val STRIPED = 3000
    }
}
