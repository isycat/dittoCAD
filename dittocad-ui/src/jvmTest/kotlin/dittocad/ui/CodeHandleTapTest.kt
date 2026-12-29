package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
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
    /** Typing paused, long enough for what is typed to be taken live. */
    private fun androidx.compose.ui.test.ComposeUiTest.pause() {
        mainClock.advanceTimeBy(PAUSE)
        waitForIdle()
    }

    private companion object {
        const val PAUSE = 1_000L
    }

    @Test
    fun aTapOnACodeVolumesTopHandleOpensItsHeightToType() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        fun top() = session.scene.faces.filter { makerOf(it.face.name).value == "F2" && it.face.surface is Plane }
            .maxBy { face -> face.face.edges.maxOf { it.startVertex.position.z } }
        fun height() = top().face.edges.maxOf { it.startVertex.position.z }
        session.view.select(Selection.Faces(listOf(top())))
        val handle = checkNotNull(handlesShown(session)).second.single()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNode(hasTestTag("$DRAG_HANDLE:${handle.name}")).performMouseInput {
            moveTo(center)
            press()
            release()
        }
        waitForIdle()
        val field = typedIn(hasTestTag("$NUMBER_FIELD:${handle.name}") and hasAnyAncestor(hasTestTag(SIZE_EDITOR)))
        field.assertIsFocused()
        val node = field.fetchSemanticsNode()
        val text = node.config[SemanticsProperties.EditableText].text
        val selected = node.config[SemanticsProperties.TextSelectionRange]
        assertEquals("20", text.substring(selected.start, selected.end), "its number selected, to be typed over: $text")
        // Each digit taken live as typing pauses: the box stays open and focused till Enter (owner, 2026-11-19).
        field.performTextInput("3")
        pause()
        assertEquals(3.0, height(), 1e-6, "the first digit taken live")
        field.assertIsFocused()
        field.performTextInput("0")
        pause()
        assertEquals(30.0, height(), 1e-6, "the box's top moved to the height typed, live")
        field.assertIsFocused()
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(30.0, height(), 1e-6, "Enter keeps it")
        onAllNodes(hasTestTag(SIZE_EDITOR)).assertCountEquals(0)
    }

    /** The smoke model with its block's top picked, shown, its handle tapped: the box open, focused, and the top's height. */
    private fun androidx.compose.ui.test.ComposeUiTest.tapped(): Pair<Session, () -> Double> {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        fun top() = session.scene.faces.filter { makerOf(it.face.name).value == "F2" && it.face.surface is Plane }
            .maxBy { face -> face.face.edges.maxOf { it.startVertex.position.z } }
        session.view.select(Selection.Faces(listOf(top())))
        val handle = checkNotNull(handlesShown(session)).second.single()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNode(hasTestTag("$DRAG_HANDLE:${handle.name}")).performMouseInput {
            moveTo(center)
            press()
            release()
        }
        waitForIdle()
        return session to { top().face.edges.maxOf { it.startVertex.position.z } }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.typeLive(session: Session) {
        val field = typedIn(hasAnyAncestor(hasTestTag(SIZE_EDITOR)) and hasTestTag("$NUMBER_FIELD:${session.view.editingSize}"))
        field.performTextInput("3")
        pause()
        field.performTextInput("0")
        pause()
    }

    @Test
    fun escapeCancelsTheWholeEditLeavingNothingToUndo() = uiTest {
        val (session, height) = tapped()
        typeLive(session)
        assertEquals(30.0, height(), 1e-6, "taken live")
        typedIn(hasAnyAncestor(hasTestTag(SIZE_EDITOR)) and hasTestTag("$NUMBER_FIELD:${session.view.editingSize}"))
            .performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(20.0, height(), 1e-6, "Escape puts back the height from before the box opened")
        onAllNodes(hasTestTag(SIZE_EDITOR)).assertCountEquals(0)
        assertEquals(false, session.canUndo, "nothing left to undo")
        assertEquals(false, session.canRedo, "nor to redo")
    }

    @Test
    fun enterMakesAllTakenLiveOneUndoStep() = uiTest {
        val (session, height) = tapped()
        typeLive(session)
        typedIn(hasAnyAncestor(hasTestTag(SIZE_EDITOR)) and hasTestTag("$NUMBER_FIELD:${session.view.editingSize}"))
            .performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(30.0, height(), 1e-6)
        session.undo()
        waitForIdle()
        assertEquals(20.0, height(), 1e-6, "one undo takes back every digit typed")
        assertEquals(false, session.canUndo, "and is the only step")
    }
}
