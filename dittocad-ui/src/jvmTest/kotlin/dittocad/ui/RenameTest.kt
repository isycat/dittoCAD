package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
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
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchFeature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Everything named is renamed from its own menu, its row shown to rename in (regression case 278); leaving a field being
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
        session.add("plane", ConstructionFeature(Datum.Plane()))
        val sketch = session.part.features.first { it.definition is SketchFeature }.id
        val plane = session.part.features.first { it.definition is ConstructionFeature }.id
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
    fun anOpenSketchIsRenamedInItsRowAndStaysOpen() = uiTest {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        session.newSketch()
        val sketch = checkNotNull(session.view.sketch.feature)
        waitForIdle()
        assertTrue(workspace.runCommand(Commands.RENAME))
        waitForIdle()
        onNode(typedInto(ROW_RENAME)).performTextReplacement("outline")
        typedIn(hasTestTag(ROW_RENAME)).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("outline", session.part.feature(sketch).name)
        assertEquals(sketch, session.view.sketch.feature, "the sketch stays open")
        onNodeWithTag(ROW_RENAME).assertDoesNotExist()
    }

    @Test
    fun renamingAVolumeInAFoldedElementOpensItsRowWithTheNameSelected() = uiTest {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        row("bore").assertDoesNotExist()
        session.view.select(Selection.Feature(FeatureId("F3")))
        assertTrue(workspace.runCommand(Commands.RENAME))
        waitForIdle()
        onNodeWithTag(ROW_RENAME).assertExists()
        onNode(typedInto(ROW_RENAME)).performTextReplacement("counterbore")
        row("plate").performClick()
        waitForIdle()
        assertEquals("counterbore", session.part.feature(FeatureId("F3")).name, "a click on another row confirms")
        assertEquals(Selection.Feature(FeatureId("F1")), session.view.selection, "and picks that row")
        onNodeWithTag(ROW_RENAME).assertDoesNotExist()
    }

    @Test
    fun aValueTypedInTheInspectorIsTakenByAClickOnTheModel() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        session.view.select(Selection.Feature(FeatureId("F3")))
        waitForIdle()
        onNodeWithTag("$NUMBER_FIELD:Radius").performClick()
        numberField("Radius").performTextReplacement("9 mm")
        onNodeWithContentDescription("model view").performMouseInput { click(Offset(CORNER, CORNER)) }
        waitForIdle()
        val circle = (session.part.feature(FeatureId("F3")).definition as ExtrudeFeature).profile as ProfileDefinition.Circle
        assertEquals("9 mm", circle.radius)
        onNodeWithTag(APP_ROOT).assertExists()
    }

    @Test
    fun aParametersNameHasRenameOnItsMenuAndEverythingThatReadsItFollows() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        session.view.select(Selection.Part(session.active))
        waitForIdle()
        onNodeWithTag("$PARAMETER_ROW:thickness").performMouseInput { click(onName, MouseButton.Secondary) }
        waitForIdle()
        onNodeWithText("Rename").performClick()
        waitForIdle()
        onNode(NAME_TYPED, useUnmergedTree = true).performTextReplacement("depth")
        onNode(NAME_TYPED, useUnmergedTree = true).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        val names = session.parametersOf(ParameterScope.OfPart(session.active)).map { it.name }
        assertTrue("depth" in names && "thickness" !in names, "$names")
        assertTrue(session.part.features.none { "thickness" in it.definition.toString() }, "what read it follows")
    }

    @Test
    fun aDoubleClickOnAParametersNameRenamesItInPlaceRefusingANameItCannotTake() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        session.view.select(Selection.Part(session.active))
        waitForIdle()
        val scope = ParameterScope.OfPart(session.active)
        val before = session.document
        onNodeWithTag("$PARAMETER_ROW:thickness").performMouseInput { doubleClick(onName) }
        waitForIdle()
        onNode(NAME_TYPED, useUnmergedTree = true).assertIsFocused()
        // Escape puts the name back, changing nothing.
        onNode(NAME_TYPED, useUnmergedTree = true).performTextReplacement("depth")
        onNode(NAME_TYPED, useUnmergedTree = true).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNode(NAME_TYPED, useUnmergedTree = true).assertDoesNotExist()
        assertEquals(before, session.document, "Escape renames nothing")
        // A name already taken, and one that is no name, are refused with why; Enter takes neither.
        onNodeWithTag("$PARAMETER_ROW:thickness").performMouseInput { doubleClick(onName) }
        waitForIdle()
        onNode(NAME_TYPED, useUnmergedTree = true).performTextReplacement("hole")
        onNodeWithText("hole is already a parameter").assertExists()
        onNode(NAME_TYPED, useUnmergedTree = true).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        onNode(NAME_TYPED, useUnmergedTree = true).assertIsFocused()
        onNode(NAME_TYPED, useUnmergedTree = true).performTextReplacement("2wide")
        onNodeWithText("'2wide' is not a name: a letter or _, then letters, digits or _").assertExists()
        onNode(NAME_TYPED, useUnmergedTree = true).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(before, session.document, "a refused name renames nothing")
        // A name it can take: Enter renames it, and every expression that read it reads the new name.
        onNode(NAME_TYPED, useUnmergedTree = true).performTextReplacement("depth")
        onNodeWithText("is not a name", substring = true).assertDoesNotExist()
        onNode(NAME_TYPED, useUnmergedTree = true).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        onNode(NAME_TYPED, useUnmergedTree = true).assertDoesNotExist()
        val names = session.parametersOf(scope).map { it.name }
        assertTrue("depth" in names && "thickness" !in names, "$names")
        val read = before.parts.single { it.id == session.active }.features.count { "thickness" in it.definition.toString() }
        assertTrue(read > 0, "the sample reads thickness somewhere")
        assertTrue(session.part.features.none { "thickness" in it.definition.toString() }, "what read it follows")
        assertEquals(read, session.part.features.count { "depth" in it.definition.toString() })
        onNodeWithTag("$PARAMETER_ROW:depth").assertExists()
    }

    private companion object {
        const val CORNER = 400f
    }
}
