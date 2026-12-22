package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import dittocad.model.document.DraftFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneReference
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every x, y and z a feature has is the one folded row of three values, each edited in place without its unit, its
 * parameters' names links as in any value.
 */
@OptIn(ExperimentalTestApi::class)
class VectorFieldsTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)
    private val plate = FeatureId("F1")

    private fun added(definition: FeatureDefinition): FeatureId =
        session.part.adding("added", definition).let { (part, id) -> session.change(part).let { id } }

    private fun definitionOf(id: FeatureId) = session.part.feature(id).definition

    @Test
    fun aDraftsNeutralPointIsOneRowOfThree() = uiTest {
        val draft = added(DraftFeature(listOf(FaceReference("F1.side0"))))
        session.view.select(Selection.Feature(draft))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$XYZ_FIELD:Through:z").performTextReplacement("5")
        onNodeWithTag("$XYZ_FIELD:Through:z").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(PlaneReference.Principal(SketchPlane.XY, listOf("0 mm", "0 mm", "5 mm")), (definitionOf(draft) as DraftFeature).plane)
    }

    @Test
    fun aPatternsCentreIsOneRowOfThree() = uiTest {
        val pattern = added(PatternFeature(plate, Placement.Around()))
        session.view.select(Selection.Feature(pattern))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$XYZ_FIELD:Through:x").performTextReplacement("thickness")
        onNodeWithTag("$XYZ_FIELD:Through:x").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("thickness", ((definitionOf(pattern) as PatternFeature).placement as Placement.Around).origin[0])
    }

    @Test
    fun aSketchsLocationIsOneRowOfThree() = uiTest {
        val sketch = added(SketchFeature(dittocad.model.document.SketchDefinition()))
        session.view.select(Selection.Feature(sketch))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$XYZ_FIELD:$LOCATION_ROW:y").performTextReplacement("7")
        onNodeWithTag("$XYZ_FIELD:$LOCATION_ROW:y").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("7 mm", (definitionOf(sketch) as SketchFeature).sketch.origin[1])
    }

    @Test
    fun ctrlEnterOnAParametersNameInAFoldedValueGoesToIt() = uiTest {
        val pattern = added(PatternFeature(plate, Placement.Around(origin = listOf("hole", "0 mm", "0 mm"))))
        session.view.select(Selection.Feature(pattern))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$XYZ_FIELD:Through:x").performClick()
        onNodeWithTag("$XYZ_FIELD:Through:x").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        waitForIdle()
        assertEquals(Selection.Part(session.active), session.view.selection, "the part's parameters show")
        onNodeWithTag("$NUMBER_FIELD:hole").assertIsFocused()
    }

    @Test
    fun withCtrlHeldAParametersNameUnderThePointerInAFoldedValueLightsUp() = uiTest {
        val pattern = added(PatternFeature(plate, Placement.Around(origin = listOf("hole", "0 mm", "0 mm"))))
        session.view.select(Selection.Feature(pattern))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        val field = onNodeWithTag("$XYZ_FIELD:Through:x")
        val box = field.fetchSemanticsNode().boundsInRoot
        fun shot() = onRoot().captureToImage().toPixelMap().let { pixels ->
            (box.left.toInt() until box.right.toInt()).flatMap { x -> (box.top.toInt() until box.bottom.toInt()).map { y -> pixels[x, y] } }
        }
        field.performMouseInput { moveTo(Offset(NAME_AT, height / 2f)) }
        waitForIdle()
        val plain = shot()
        field.performKeyInput { keyDown(Key.CtrlLeft) }
        field.performMouseInput { moveTo(Offset(NAME_AT + 1f, height / 2f)) }
        waitForIdle()
        val lit = shot()
        field.performKeyInput { keyUp(Key.CtrlLeft) }
        val changed = plain.indices.count { plain[it] != lit[it] }
        assertTrue(changed > LIT_PIXELS, "the name under the pointer lights up: $changed pixels changed")
    }

    private companion object {
        // Into "hole" from the box's left edge, past its inset.
        const val NAME_AT = 14f
        const val LIT_PIXELS = 20
    }
}
