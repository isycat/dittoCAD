package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The mouse's back and forward buttons, and Alt with the arrows, step through where the user has been: what was picked,
 * and the part, element, operation and sketch being edited. It is no undo: the document never changes.
 */
@OptIn(ExperimentalTestApi::class)
class SelectionStepsTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val faces = sample.view.shown.faces

    @Test
    fun picksAreStepsBackAndForward() {
        val (a, b, c) = faces.take(3)
        sample.view.select(a)
        sample.view.select(b)
        sample.view.select(c, adding = true)
        sample.view.steps.back()
        assertEquals(Selection.Faces(listOf(b)), sample.view.selection)
        sample.view.steps.back()
        assertEquals(Selection.Faces(listOf(a)), sample.view.selection)
        sample.view.steps.back()
        assertEquals(Selection.Empty, sample.view.selection, "back to where the part opened, nothing picked")
        assertFalse(sample.view.steps.canGoBack)
        sample.view.steps.forward()
        sample.view.steps.forward()
        assertEquals(Selection.Faces(listOf(b)), sample.view.selection)
        assertTrue(sample.view.steps.canGoForward)
    }

    @Test
    fun pickingWhatIsPickedIsNoStepAndANewPickDropsTheStepsForward() {
        val (a, b, c) = faces.take(3)
        sample.view.select(a)
        sample.view.select(a)
        sample.view.select(Selection.Faces(listOf(a)))
        sample.view.select(b)
        sample.view.steps.back()
        assertEquals(Selection.Faces(listOf(a)), sample.view.selection)
        sample.view.steps.back()
        assertEquals(Selection.Empty, sample.view.selection, "picking a again took no step")
        sample.view.steps.forward()
        sample.view.select(c)
        assertFalse(sample.view.steps.canGoForward, "b, forward of a, is gone")
        sample.view.steps.back()
        assertEquals(Selection.Faces(listOf(a)), sample.view.selection)
    }

    @Test
    fun theHistoryHoldsFiftySteps() {
        repeat(60) { sample.view.select(faces[it % 2]) }
        val back = generateSequence { sample.view.steps.canGoBack.also { if (it) sample.view.steps.back() } }.takeWhile { it }.count()
        assertEquals(49, back, "fifty places, the last of them where the user is")
        assertEquals(Selection.Faces(listOf(faces[0])), sample.view.selection, "the eleventh pick, the 50th before the last")
    }

    @Test
    fun editContextsAreStepsAndNothingInTheDocumentChanges() {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        val boss = ElementId("E1")
        val bore = FeatureId("F3")
        val document = bracket.document
        bracket.view.enter(boss)
        bracket.view.select(Selection.Feature(bore))
        bracket.view.enter(boss, bore)
        bracket.view.steps.back()
        assertEquals(boss to null, bracket.view.editing to bracket.view.operation)
        assertEquals(Selection.Feature(bore), bracket.view.selection)
        bracket.view.steps.back()
        assertEquals(Selection.Element(boss), bracket.view.selection, "the boss as it opened, selected (report 327)")
        bracket.view.steps.back()
        assertEquals(null, bracket.view.editing, "back in the part")
        bracket.view.steps.forward()
        bracket.view.steps.forward()
        bracket.view.steps.forward()
        assertEquals(bore, bracket.view.operation, "the bore's own context again")
        assertEquals(document, bracket.document)
        assertFalse(bracket.canUndo, "no step is an edit")
    }

    @Test
    fun picksInASketchAreSteps() {
        val (sketch, points) = (0 until 3).fold(SketchDefinition() to emptyList<SketchPointId>()) { (drawn, ids), i ->
            drawn.addingPoint(i * 10.0, 0.0).let { (next, id) -> next to ids + id }
        }
        val drawing = Session(Part().adding("outline", SketchFeature(sketch)).first, "drawing")
        val outline = drawing.part.features.single().id
        drawing.view.sketch.open(outline)
        drawing.view.sketch.pick(SketchItem.Point(points[0]), adding = false)
        drawing.view.sketch.pick(SketchItem.Point(points[1]), adding = true)
        drawing.view.steps.back()
        assertEquals(listOf(SketchItem.Point(points[0])), drawing.view.sketch.picked)
        drawing.view.steps.back()
        drawing.view.steps.back()
        assertEquals(null, drawing.view.sketch.feature, "before the sketch was open")
        drawing.view.steps.forward()
        assertEquals(outline, drawing.view.sketch.feature)
    }

    @Test
    fun aStepTakesNothingAnEditTookAway() {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        val slots = FeatureId("F4")
        bracket.view.select(Selection.Feature(slots))
        bracket.view.select(Selection.Empty)
        bracket.view.select(Selection.Feature(slots))
        assertTrue(Workspace(bracket).runKeys("Delete"))
        bracket.view.steps.back()
        bracket.view.steps.back()
        assertEquals(Selection.Empty, bracket.view.selection, "the slots are gone, so nothing is picked")
    }

    @Test
    fun altAndTheArrowsStep() {
        val (a, b) = faces.take(2)
        sample.view.select(a)
        sample.view.select(b)
        assertTrue(workspace.runKeys("Ctrl+Alt+Left"))
        assertEquals(Selection.Faces(listOf(a)), sample.view.selection)
        assertTrue(workspace.runKeys("Ctrl+Alt+Right"))
        assertEquals(Selection.Faces(listOf(b)), sample.view.selection)
        assertFalse(workspace.runKeys("Ctrl+Alt+Right"), "nothing forward of b")
    }

    @Test
    fun theMouseSideButtonsStepAnywhereInTheWindowTheTabBarToo() = uiTest {
        val (a, b) = faces.take(2)
        setContent { DittoScreen(workspace) }
        sample.view.select(a)
        sample.view.select(b)
        waitForIdle()
        onNodeWithTag(APP_ROOT).performMouseInput {
            // In the document, under the host's tabs.
            moveTo(center)
            press(MouseButton(BACK_BUTTON))
            release(MouseButton(BACK_BUTTON))
        }
        waitForIdle()
        assertEquals(Selection.Faces(listOf(a)), sample.view.selection)
        onNodeWithTag(APP_ROOT).performMouseInput {
            press(MouseButton(FORWARD_BUTTON))
            release(MouseButton(FORWARD_BUTTON))
        }
        waitForIdle()
        assertEquals(Selection.Faces(listOf(b)), sample.view.selection)
        onNodeWithTag(APP_ROOT).performMouseInput {
            // Over the host's tab bar, above the document.
            moveTo(androidx.compose.ui.geometry.Offset(width / 2f, -HOST_BAR_MIDDLE))
            press(MouseButton(BACK_BUTTON))
            release(MouseButton(BACK_BUTTON))
        }
        waitForIdle()
        assertEquals(Selection.Faces(listOf(a)), sample.view.selection, "the back button steps over the tab bar too")
    }

    private companion object {
        // How far above the document the middle of the host's tab bar is, in pixels.
        const val HOST_BAR_MIDDLE = 20f

        // The buttons' numbers as the platform gives them: back, then forward.
        const val BACK_BUTTON = 3
        const val FORWARD_BUTTON = 4
    }
}
