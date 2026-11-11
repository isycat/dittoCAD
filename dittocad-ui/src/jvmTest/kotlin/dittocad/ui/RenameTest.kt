package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.Datum
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Everything named is renamed from its own menu, its row shown to rename in (owner report 278); leaving a field being
 * edited for anywhere else confirms it, and the click does what it does (279).
 */
@OptIn(ExperimentalTestApi::class)
class RenameTest {
    private fun ComposeUiTest.row(name: String) = onNode(hasTestTag(VOLUME_ROW) and hasText(name, substring = true))

    @Test
    fun aPartAnElementAVolumeASketchAndAPlaneEachOfferRenameOnTheirMenu() {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val session = checkNotNull(workspace.front)
        session.newSketch()
        session.view.sketch.open(null)
        session.add("plane", FeatureDefinition.Construction(Datum.Plane()))
        val sketch = session.part.features.first { it.definition is FeatureDefinition.Sketch }.id
        val plane = session.part.features.first { it.definition is FeatureDefinition.Construction }.id
        listOf(
            Selection.Part(session.active),
            Selection.Element(session.part.elements.first().id),
            Selection.Feature(FeatureId("F1")),
            Selection.Feature(sketch),
            Selection.Feature(plane),
        ).forEach { named ->
            session.view.select(named)
            assertTrue(Commands.RENAME in menuGroups(workspace).flatten().map { it.id }, "$named offers Rename")
        }
    }

    @Test
    fun renamingAVolumeInAFoldedElementOpensItsRowWithTheNameSelected() = runComposeUiTest {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val session = checkNotNull(workspace.front)
        setContent { App(workspace) }
        row("bore").assertDoesNotExist()
        session.view.select(Selection.Feature(FeatureId("F3")))
        assertTrue(workspace.runCommand(Commands.RENAME))
        waitForIdle()
        onNodeWithTag(ROW_RENAME).assertExists()
        onNodeWithTag(ROW_RENAME).performTextReplacement("counterbore")
        row("plate").performClick()
        waitForIdle()
        assertEquals("counterbore", session.part.feature(FeatureId("F3")).name, "a click on another row confirms")
        assertEquals(Selection.Feature(FeatureId("F1")), session.view.selection, "and picks that row")
        onNodeWithTag(ROW_RENAME).assertDoesNotExist()
    }

    @Test
    fun aValueTypedInTheInspectorIsTakenByAClickOnTheModel() = runComposeUiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        setContent { App(workspace) }
        session.view.select(Selection.Feature(FeatureId("F3")))
        waitForIdle()
        onNodeWithTag("$NUMBER_FIELD:Radius").performClick()
        onNodeWithTag("$NUMBER_FIELD:Radius").performTextReplacement("9 mm")
        onNodeWithContentDescription("model view").performMouseInput { click(Offset(CORNER, CORNER)) }
        waitForIdle()
        val circle = (session.part.feature(FeatureId("F3")).definition as FeatureDefinition.Extrude).profile as ProfileDefinition.Circle
        assertEquals("9 mm", circle.radius)
        onNodeWithTag(APP_ROOT).assertExists()
    }

    @Test
    fun aParametersNameHasRenameOnItsMenuAndEverythingThatReadsItFollows() = runComposeUiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        setContent { App(workspace) }
        session.view.select(Selection.Part(session.active))
        waitForIdle()
        onNodeWithTag("$PARAMETER_NAME:thickness").performMouseInput { click(center, MouseButton.Secondary) }
        waitForIdle()
        onNodeWithText("Rename").performClick()
        waitForIdle()
        onNodeWithTag(PARAMETER_RENAME).performTextReplacement("depth")
        onNodeWithTag(PARAMETER_RENAME).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        val names = session.parametersOf(ParameterScope.OfPart(session.active)).map { it.name }
        assertTrue("depth" in names && "thickness" !in names, "$names")
        assertTrue(session.part.features.none { "thickness" in it.definition.toString() }, "what read it follows")
    }

    private companion object {
        const val CORNER = 400f
    }
}
