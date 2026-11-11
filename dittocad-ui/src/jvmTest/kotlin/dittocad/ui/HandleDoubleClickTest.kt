package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The second click of a double click goes to what the first hit, never to a handle the first brought (owner report 294). */
@OptIn(ExperimentalTestApi::class)
class HandleDoubleClickTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val plate = FeatureId("F1")
    private val top = sample.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.top") }

    private fun ComposeUiTest.view() = onNodeWithContentDescription("model view")

    /** Where a share [along] the way out the picked top face's arrow is, on the screen. */
    private fun ComposeUiTest.onTopArrow(along: Float): Offset {
        val handle = assertNotNull(handlesShown(sample)).second.single { it.gizmoAxis == null }
        val size = view().fetchSemanticsNode().size
        val screen = assertNotNull(onScreen(handle, sample.view.camera, size.width, size.height))
        return screen.at + screen.along * (with(density) { FACE_ARROW.toPx() } * along)
    }

    @Test
    fun aHandleTheFirstClickBringsUnderThePointerLeavesTheSecondToTheDoubleClick() = runComposeUiTest {
        setContent { App(Workspace(sample)) }
        sample.view.select(top)
        waitForIdle()
        val at = onTopArrow(NEAR_FOOT)
        sample.view.select(Selection.Empty)
        waitForIdle()
        view().performMouseInput { click(at) }
        waitForIdle()
        assertEquals(Selection.Faces(listOf(top)), sample.view.selection, "the first click picks the face, its handle under the pointer")
        view().performMouseInput { click(at) }
        waitForIdle()
        assertNull(sample.view.reaching, "the handle took nothing")
        assertEquals(Selection.Feature(plate), sample.view.selection, "the double click selects the plate whole")
    }

    private companion object {
        const val NEAR_FOOT = 0.2f
    }
}
