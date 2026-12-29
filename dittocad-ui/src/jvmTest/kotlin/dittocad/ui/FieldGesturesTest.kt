package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.withKeyDown
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** What a number field of the inspector does with the keys and the mouse, in the whole window. */
@OptIn(ExperimentalTestApi::class)
class FieldGesturesTest {
    private val pair = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "20 mm")).first
        .adding("post", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "30 mm")).first
    private val session = Session(pair, "blocks")
    private val block = pair.features[0].id
    private val post = pair.features[1].id

    private fun distance(of: FeatureId = block) = (session.part.feature(of).definition as ExtrudeFeature).distance

    private fun open(picked: Selection = Selection.Feature(block), then: ComposeUiTest.() -> Unit) = uiTest {
        session.view.select(picked)
        setContent { DittoScreen(Workspace(session)) }
        waitForIdle()
        then()
    }

    private fun ComposeUiTest.window() = onAllNodes(isRoot())[0]

    private fun ComposeUiTest.presses(key: Key, held: Key? = null) {
        numberText("Distance").performKeyInput { if (held == null) pressKey(key) else withKeyDown(held) { pressKey(key) } }
        waitForIdle()
    }

    private fun ComposeUiTest.middle(): Offset = onNode(hasTestTag("$NUMBER_FIELD:Distance")).fetchSemanticsNode().boundsInRoot.center

    private fun ComposeUiTest.typed(): Boolean = onAllNodes(textOf(hasTestTag("$NUMBER_FIELD:Distance"))).fetchSemanticsNodes().isNotEmpty()

    /** The field pulled sideways [by] pixels, a pixel at a time, [held] all the while. */
    private fun ComposeUiTest.pulls(by: Int, held: Key? = null, release: Boolean = true) {
        val from = middle()
        window().performMultiModalInput {
            held?.let { key { keyDown(it) } }
            mouse {
                moveTo(from)
                press()
                repeat(by) { moveBy(Offset(1f, 0f)) }
                if (release) release()
            }
            held?.let { key { keyUp(it) } }
        }
        waitForIdle()
    }

    private fun millimetres() = distance().removeSuffix("mm").trim().toDouble()

    @Test
    fun aRefusedValueStaysTypedOnEnter() = open {
        numberField("Distance").performTextReplacement("20 +")
        presses(Key.Enter)
        assertEquals("20 mm", distance())
        assertTrue(typed(), "still typed in")
    }

    @Test
    fun escapePutsTheValueBackAndASecondLeaves() = open {
        numberField("Distance").performTextReplacement("35")
        presses(Key.Escape)
        assertEquals("20 mm", distance())
        if (typed()) presses(Key.Escape)
        assertTrue(!typed(), "left")
        assertEquals(Selection.Feature(block), session.view.selection, "and nothing more")
    }

    @Test
    fun aPullSidewaysChangesTheNumberAsOneStepAndShiftMakesItFiner() = open {
        val steps = session.undoSteps.size
        pulls(2)
        assertEquals("20 mm", distance(), "not yet a pull")
        window().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        pulls(40)
        val coarse = millimetres() - 20
        assertTrue(coarse > 0, "changed by $coarse")
        assertEquals(steps + 1, session.undoSteps.size)
        session.undo()
        waitForIdle()
        assertEquals("20 mm", distance())
        pulls(40, Key.ShiftLeft)
        assertEquals(coarse / 10, millimetres() - 20, coarse / 10 * 0.3, "ten times finer than $coarse")
    }

    @Test
    fun escapeDuringAPullPutsTheNumberBack() = open {
        val steps = session.undoSteps.size
        pulls(40, release = false)
        assertNotEquals("20 mm", distance())
        window().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals("20 mm", distance())
        window().performMouseInput { release() }
        waitForIdle()
        assertEquals("20 mm", distance())
        assertEquals(steps, session.undoSteps.size)
    }

    @Test
    fun aSumIsWorkedOut() = open {
        listOf("20+4" to 24.0, "1in + 2" to 27.4).forEach { (sum, comes) ->
            numberField("Distance").performTextReplacement(sum)
            presses(Key.Enter)
            assertEquals(comes, millimetresOf(distance()), 1e-6, sum)
        }
    }

    private fun millimetresOf(expression: String): Double = checkNotNull(lengthOf(expression, emptyMap())) { expression }

    @Test
    fun upAndDownStepTheNumberTenWithShiftAndATenthWithAlt() = open {
        numberField("Distance")
        listOf(null to 1.0, Key.ShiftLeft to 10.0, Key.AltLeft to 0.1).forEach { (held, step) ->
            val before = millimetres()
            presses(Key.DirectionUp, held)
            assertEquals(before + step, millimetres(), 1e-9, "up with $held")
            presses(Key.DirectionDown, held)
            assertEquals(before, millimetres(), 1e-9, "down with $held")
        }
    }

    @Test
    fun theWheelOverAFieldLeavesItsValue() = open {
        val at = middle()
        window().performMouseInput {
            moveTo(at)
            repeat(5) { scroll(1f) }
        }
        waitForIdle()
        assertEquals("20 mm", distance())
    }

    @Test
    fun severalThatDifferReadMixedAndTypingSetsAll() = open(Selection.Rows(listOf(Selection.Feature(block), Selection.Feature(post)))) {
        assertTrue(onAllNodesWithText("Mixed").fetchSemanticsNodes().isNotEmpty(), "reads Mixed")
        numberField("Distance").performTextReplacement("25")
        presses(Key.Enter)
        assertEquals(listOf("25 mm", "25 mm"), listOf(distance(block), distance(post)))
    }

    @Test
    fun aRightClickInAFieldOffersTheClipboardAndSelectAll() = open {
        numberField("Distance").performMouseInput { rightClick() }
        waitForIdle()
        listOf("Cut", "Copy", "Paste", "Select all").forEach {
            assertTrue(onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty(), "$it is offered")
        }
    }
}
