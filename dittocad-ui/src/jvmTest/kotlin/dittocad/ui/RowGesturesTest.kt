package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.pressKey
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The elements panel's rows taken in hand as in any list: chosen, carried together, let go of by Escape, scrolled. */
@OptIn(ExperimentalTestApi::class)
class RowGesturesTest {
    private val bracket = Session(BracketModel.document(), BracketModel.TITLE)
    private val boss = ElementId("E1")
    private val plate = Selection.Feature(FeatureId("F1"))
    private val slots = Selection.Feature(FeatureId("F4"))

    private fun ComposeUiTest.shown(session: Session = bracket): Workspace {
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        return workspace
    }

    /** All of the window, where a place is as every node's bounds in it say. */
    private fun ComposeUiTest.window() = onAllNodes(isRoot())[0]

    private fun ComposeUiTest.at(tag: String, name: String): Offset =
        onNode(hasTestTag(tag) and hasText(name, substring = true)).fetchSemanticsNode().boundsInRoot.center

    private fun ComposeUiTest.pull(from: Offset, to: Offset) = window().performMouseInput {
        moveTo(from)
        press()
        repeat(STEPS) { moveBy((to - from) / STEPS.toFloat()) }
    }

    @Test
    fun aClickBesideTheRowsPicksNothing() = uiTest {
        val workspace = shown()
        onNode(hasTestTag(VOLUME_ROW) and hasText("plate", substring = true)).performClick()
        waitForIdle()
        assertEquals(plate, bracket.view.selection)
        val foot = workspace.at(Panel.ELEMENTS).bottomCenter
        window().performMouseInput {
            moveTo(foot)
            press()
            repeat(STEPS) { moveBy(Offset(0f, TALLER / STEPS)) }
            release()
        }
        waitForIdle()
        val last = onNode(hasTestTag(VOLUME_ROW) and hasText("slots", substring = true)).fetchSemanticsNode().boundsInRoot
        val panel = workspace.at(Panel.ELEMENTS)
        assertTrue(panel.bottom > last.bottom + TALLER / 2, "room under the rows: $panel, $last")
        window().performMouseInput { click(Offset(last.center.x, panel.bottom - TALLER / 4)) }
        waitForIdle()
        assertEquals(Selection.Empty, bracket.view.selection)
    }

    @Test
    fun rowsPickedTogetherAreCarriedTogetherAsOneStep() = uiTest {
        shown()
        onNode(hasTestTag(VOLUME_ROW) and hasText("plate", substring = true)).performClick()
        waitForIdle()
        onNode(hasTestTag(VOLUME_ROW) and hasText("slots", substring = true)).performMultiModalInput {
            key { keyDown(Key.CtrlLeft) }
            mouse { click() }
            key { keyUp(Key.CtrlLeft) }
        }
        waitForIdle()
        assertEquals(setOf<Selection>(plate, slots), bracket.view.selection.rows.toSet(), "both picked")
        val steps = bracket.undoSteps.size
        pull(at(VOLUME_ROW, "slots"), at(ELEMENT_ROW, "boss"))
        window().performMouseInput { release() }
        waitForIdle()
        assertEquals(listOf(boss, boss), listOf(plate, slots).map { bracket.part.feature(it.id).element }, "both went")
        assertEquals(steps + 1, bracket.undoSteps.size, "one step: ${bracket.undoSteps}")
        assertEquals(setOf<Selection>(plate, slots), bracket.view.selection.rows.toSet(), "still picked")
    }

    @Test
    fun escapeWhileARowIsCarriedPutsItBack() = uiTest {
        shown()
        val before = bracket.part
        val steps = bracket.undoSteps
        onNode(hasTestTag(VOLUME_ROW) and hasText("slots", substring = true)).performClick()
        waitForIdle()
        pull(at(VOLUME_ROW, "slots"), at(ELEMENT_ROW, "boss"))
        waitForIdle()
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        window().performMouseInput { release() }
        waitForIdle()
        assertEquals(before, bracket.part, "nothing moved")
        assertEquals(steps, bracket.undoSteps)
        assertEquals(slots, bracket.view.selection, "Escape put the row back and no more")
    }

    @Test
    fun aMiddleClickScrollsALongList() = uiTest {
        var part = Part()
        repeat(COUNT) { part = part.adding("block $it", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first }
        val session = Session(part, "blocks")
        shown(session)
        val list = onNodeWithTag(ELEMENTS_LIST).fetchSemanticsNode().boundsInRoot
        // It asks for frames for as long as it goes, so the clock goes only as told.
        mainClock.autoAdvance = false
        window().performMouseInput {
            moveTo(list.center)
            press(MouseButton.Tertiary)
            release(MouseButton.Tertiary)
            moveBy(Offset(0f, list.height / 3))
        }
        repeat(FRAMES) { mainClock.advanceTimeByFrame() }
        assertTrue(session.view.folds.list.firstVisibleItemIndex > 0, "scrolled down")
        window().performMouseInput { click(list.center) }
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(Selection.Empty, session.view.selection, "the click that ends it picks no row")
    }

    private companion object {
        const val STEPS = 6
        const val TALLER = 60f
        const val COUNT = 60
        const val FRAMES = 60
    }
}
