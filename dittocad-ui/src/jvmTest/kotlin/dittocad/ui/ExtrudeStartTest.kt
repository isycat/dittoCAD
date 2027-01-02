package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import dittocad.code.units.Dimension
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Extrude starts with its arrow held, no button pressed: a click or a number typed sets the distance, the tool still open. */
@OptIn(ExperimentalTestApi::class)
class ExtrudeStartTest {
    private val square = listOf(0.0 to 0.0, 30.0 to 0.0, 30.0 to 30.0, 0.0 to 30.0)
        .fold(SketchDefinition() to emptyList<SketchPointId>()) { (drawn, ids), (x, y) ->
            drawn.addingPoint(x, y).let { (with, id) -> with to ids + id }
        }.let { (drawn, corners) ->
            corners.indices.fold(drawn) { next, i ->
                next.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % corners.size]) }.first
            }
        }
    private val session = Session(Part().adding("outline", SketchFeature(square)).first, "started")
    private val workspace = Workspace(session)
    private val outline = session.part.features.last().id

    private fun written(id: FeatureId? = session.view.operation): String =
        (session.part.feature(checkNotNull(id)).definition as ExtrudeFeature).distance

    private fun distance(): Double = checkNotNull(quantityOf(written(), emptyMap(), Dimension.LENGTH)).value

    private fun ComposeUiTest.starts() {
        setContent { DittoScreen(workspace) }
        waitForIdle()
        session.view.select(Selection.Feature(outline))
        assertTrue(workspace.runCommand(SketchCommands.EXTRUDE))
        waitForIdle()
        assertNotNull(session.view.startingHold, "held as it starts")
    }

    /** The pointer moved over the view, no button pressed: once to come there, then up by [up]. */
    private fun ComposeUiTest.pulls(up: Float, from: Offset = Offset(500f, 420f)) {
        onRoot().performMouseInput { moveTo(from) }
        waitForIdle()
        onRoot().performMouseInput { moveTo(from - Offset(0f, up)) }
        waitForIdle()
    }

    private fun ComposeUiTest.clicks(at: Offset) {
        onRoot().performMouseInput {
            moveTo(at)
            press()
            release()
        }
        waitForIdle()
    }

    private fun ComposeUiTest.field() = onAllNodes(isFocused() and hasSetTextAction())[0]

    private fun ComposeUiTest.pointAt(distance: Double) {
        val middle = session.evaluation.sketches.getValue(outline).geometry.middle
        val tip = Vec3(middle.x, middle.y, distance)
        val model = onNodeWithContentDescription("model view")
        val size = model.fetchSemanticsNode().size
        val pixel = assertNotNull(session.view.camera.project(tip, size.width, size.height)).pixel
        model.performMouseInput { moveTo(Offset(pixel.x.toFloat(), pixel.y.toFloat())) }
        waitForIdle()
    }

    @Test
    fun theFirstMoveAlreadyPlacesTheTipUnderThePointer() = uiTest {
        starts()
        pointAt(20.0)
        assertEquals(20.0, distance(), 1e-4)
    }

    @Test
    fun theHeldArrowUsesOnlyTheLastPositionInEachFrame() = uiTest {
        starts()
        pointAt(20.0)
        mainClock.autoAdvance = false
        listOf(10, 1_000).forEach { count ->
            val before = session.view.handleSteps
            onNodeWithContentDescription("model view").performMouseInput {
                repeat(count) { moveBy(Offset(0f, -10f / count), delayMillis = 0) }
            }
            mainClock.advanceTimeByFrame()
            waitForIdle()
            assertEquals(1, session.view.handleSteps - before, "$count reports")
        }
        mainClock.autoAdvance = true
    }

    @Test
    fun thePointerSetsTheDistanceTheFirstClickLetsGoAndTheNextApplies() = uiTest {
        starts()
        val made = assertNotNull(session.view.operation)
        pulls(80f)
        val pulled = distance()
        assertTrue(pulled > 1.0, "follows the pointer: $pulled")
        clicks(Offset(500f, 340f))
        assertNull(session.view.startingHold, "the click lets go")
        assertEquals(made, session.view.operation, "and the tool stays open")
        assertEquals(pulled, distance(), "at the distance it had")
        onRoot().performMouseInput { moveTo(Offset(500f, 200f)) }
        waitForIdle()
        assertEquals(pulled, distance(), "which the pointer changes no more")
        clicks(Offset(420f, 640f))
        assertNull(session.openTool(), "a click on nothing applies it")
        assertEquals("$pulled mm", "${checkNotNull(quantityOf(written(made), emptyMap(), Dimension.LENGTH)).value} mm")
        session.undo()
        assertNull(session.part.featureOrNull(made), "all of it one step to undo")
    }

    @Test
    fun aNumberTypedLetsGoAndEnterApplies() = uiTest {
        starts()
        val made = assertNotNull(session.view.operation)
        pulls(60f)
        val editor = field().fetchSemanticsNode().config
        val text = editor[SemanticsProperties.EditableText].text
        val selected = editor[SemanticsProperties.TextSelectionRange]
        assertTrue(text.isNotEmpty())
        assertEquals(text, text.substring(selected.min, selected.max), "the pulled value is selected without a click")
        field().performTextInput("7")
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertNull(session.view.startingHold, "typing lets go")
        onRoot().performMouseInput { moveTo(Offset(500f, 200f)) }
        waitForIdle()
        assertEquals(7.0, distance(), "the number typed stays: ${written()}")
        field().performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertNull(session.openTool())
        assertEquals(7.0, checkNotNull(quantityOf(written(made), emptyMap(), Dimension.LENGTH)).value)
    }

    @Test
    fun enterAppliesAndEscapeCancelsWhileItIsHeld() = uiTest {
        val before = session.document
        starts()
        pulls(60f)
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertNull(session.openTool())
        assertEquals(before, session.document, "Escape takes it back")
        session.view.select(Selection.Feature(outline))
        assertTrue(workspace.runCommand(SketchCommands.EXTRUDE))
        waitForIdle()
        val made = assertNotNull(session.view.operation)
        pulls(60f)
        val pulled = distance()
        onRoot().performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertNull(session.openTool(), "Enter applies")
        assertNull(session.view.dragging)
        assertEquals(pulled, checkNotNull(quantityOf(written(made), emptyMap(), Dimension.LENGTH)).value)
    }

    @Test
    fun theViewTurnsAndTheMenuOpensWithTheDistanceKept() = uiTest {
        starts()
        pulls(60f)
        val pulled = distance()
        val camera = session.view.camera
        onRoot().performMouseInput {
            press()
            moveBy(Offset(40f, 0f))
            moveBy(Offset(40f, 0f))
            release()
        }
        waitForIdle()
        assertTrue(camera != session.view.camera, "the view turned")
        assertNotNull(session.view.startingHold, "still held")
        assertEquals(pulled, distance(), "the distance as it was")
        pointAt(10.0)
        val resumed = distance()
        assertEquals(10.0, resumed, 1e-4, "the next move follows the pointer in the turned view")
        onRoot().performMouseInput {
            press(MouseButton.Secondary)
            release(MouseButton.Secondary)
        }
        waitForIdle()
        assertNotNull(session.view.startingHold, "a right click cancels nothing")
        assertEquals(resumed, distance())
    }
}
