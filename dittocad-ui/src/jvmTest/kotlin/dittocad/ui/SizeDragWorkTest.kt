package dittocad.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.BlendFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * A chamfer's size dragged, as its handle drags it or the orbit check edits it, composes on each step only what shows
 * that size and the volume it changes (counted, never timed): the action bar, the title bar, the elements list and the
 * inspector round the chamfer's own fields compose nothing.
 */
@OptIn(ExperimentalTestApi::class)
class SizeDragWorkTest {
    @Test
    fun aChamferDraggedComposesItsOwnFieldsAndSizesAlone() = uiTest {
        val (part, _) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm"))
        val session = Session(part, "block")
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        settle()
        session.view.select(session.scene.faces.first())
        settle()
        val chamfer = assertNotNull(session.chamferPickedEdge("1 mm"))
        settle()
        assertEquals(Selection.Feature(chamfer), session.view.selection, "the chamfer made is selected")
        session.beginGesture()
        frame()
        PanelWork.by.clear()
        repeat(STEPS) { step ->
            session.update(chamfer) { it.copy(definition = (it.definition as BlendFeature).copy(size = "${1 + step * 0.1} mm")) }
            frame()
        }
        session.endGesture()
        listOf("DockedActionBar", "PartActions", "DittoTitleBar", "ElementsContent", "ElementRow", "InspectorContent", "Inspected")
            .forEach { assertEquals(null, PanelWork.by[it], "$it composed: ${PanelWork.by}") }
        // The chamfer's fields show its size; its heading, buttons and row show nothing of it.
        assertEquals(STEPS, PanelWork.by["DefinitionEditor"], "the chamfer's fields: ${PanelWork.by}")
        assertEquals(null, PanelWork.by["FeatureInspector"], "the chamfer's inspector round its fields: ${PanelWork.by}")
        assertEquals(null, PanelWork.by["VolumeRow"], "the chamfer's row: ${PanelWork.by}")
    }

    private fun ComposeUiTest.frame() {
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private fun ComposeUiTest.settle() = repeat(3) { frame() }

    private companion object {
        const val STEPS = 10
    }
}
