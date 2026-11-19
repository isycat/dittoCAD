package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import dittocad.kernel.geometry.Plane
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A tap on a handle whose size no dimension on the face shows, as the height of a code volume's box on its top face,
 * opens that size to type where the handle stands, focused with its value selected: typed and Enter, the face moves to it.
 */
@OptIn(ExperimentalTestApi::class)
class CodeHandleTapTest {
    @Test
    fun aTapOnACodeVolumesTopHandleOpensItsHeightToType() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        fun top() = session.scene.faces.filter { makerOf(it.face.name).value == "F2" && it.face.surface is Plane }
            .maxBy { face -> face.face.edges.maxOf { it.startVertex.position.z } }
        fun height() = top().face.edges.maxOf { it.startVertex.position.z }
        session.view.select(Selection.Faces(listOf(top())))
        val handle = checkNotNull(handlesShown(session)).second.single()
        setContent { App(Workspace(session)) }
        waitForIdle()
        onNode(hasTestTag("$DRAG_HANDLE:${handle.name}")).performMouseInput {
            moveTo(center)
            press()
            release()
        }
        waitForIdle()
        val field = onNode(hasTestTag("$NUMBER_FIELD:${handle.name}") and hasAnyAncestor(hasTestTag(SIZE_EDITOR)))
        field.assertIsFocused()
        val node = field.fetchSemanticsNode()
        val text = node.config[SemanticsProperties.EditableText].text
        val selected = node.config[SemanticsProperties.TextSelectionRange]
        assertEquals("20", text.substring(selected.start, selected.end), "its number selected, to be typed over: $text")
        field.performTextInput("30")
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(30.0, height(), 1e-6, "the box's top moved to the height typed")
    }
}
