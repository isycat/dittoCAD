package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Keys act where their scope says (report 366): a sketch's own commands in a sketch, the rest everywhere; the same keys
 * bound in both run the sketch's in a sketch and the other elsewhere, and conflict only where their scopes meet.
 */
@OptIn(ExperimentalTestApi::class)
class KeyScopeTest {
    private val dimension = SketchCommands.constraintCommand(ConstraintKind.DIMENSION)

    @Test
    fun aSketchsCommandsActInASketchAndTheRestEverywhere() {
        val keymap = Keymap()
        assertEquals(setOf(KeyScope.SKETCH), keymap.scopesOf(dimension))
        assertEquals(setOf(KeyScope.ALL), keymap.scopesOf(Commands.FRAME_ALL))
        assertEquals(setOf(KeyScope.ALL), keymap.scopesOf(SketchCommands.NEW_SKETCH), "a sketch is made from outside one")
        assertEquals(dimension, keymap.commandFor("D", setOf(KeyScope.SKETCH, KeyScope.ALL)))
        assertNull(keymap.commandFor("D", setOf(KeyScope.ALL)), "outside a sketch D runs nothing")
    }

    @Test
    fun theSameKeysRunTheSketchsCommandInASketchAndTheOtherElsewhere() {
        val preferences = RunPreferences()
        val keymap = Keymap(preferences)
        keymap.copy("Mine")
        keymap.bind(Commands.FRAME_ALL, "D")
        assertEquals("D", keymap.keysFor(dimension), "no conflict: their scopes do not meet")
        assertEquals(Commands.FRAME_ALL, keymap.commandFor("D", setOf(KeyScope.ALL)))
        assertEquals(dimension, keymap.commandFor("D", setOf(KeyScope.SKETCH, KeyScope.ALL)), "the sketch's wins in a sketch")

        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        val session = checkNotNull(workspace.front)
        assertEquals(setOf(KeyScope.ALL), workspace.keyScopes())
        session.newSketch()
        checkNotNull(session.view.sketch.feature) { "a sketch open" }
        assertEquals(setOf(KeyScope.SKETCH, KeyScope.ALL), workspace.keyScopes())
    }

    @Test
    fun keysMadeToActWhereOthersActTakeThemAndAreKept() {
        val preferences = RunPreferences()
        val keymap = Keymap(preferences)
        keymap.copy("Mine")
        keymap.bind(Commands.FRAME_ALL, "D")
        keymap.scope(Commands.FRAME_ALL, setOf(KeyScope.SKETCH, KeyScope.ALL))
        assertNull(keymap.keysFor(dimension), "in a sketch too, it takes D from Dimension")
        assertEquals(Commands.FRAME_ALL, keymap.holderOf("D", setOf(KeyScope.SKETCH), dimension))
        val next = Keymap(preferences)
        assertEquals(setOf(KeyScope.SKETCH, KeyScope.ALL), next.scopesOf(Commands.FRAME_ALL), "kept for the next run")
        next.reset(Commands.FRAME_ALL)
        next.reset(dimension)
        assertEquals(setOf(KeyScope.ALL), next.scopesOf(Commands.FRAME_ALL))
        assertEquals("D", next.keysFor(dimension))
        assertNull(preferences["keys.1.scope.${Commands.FRAME_ALL}"], "nothing kept where it is the command's own")
    }

    @Test
    fun eachKeyRowShowsItsScopesAsIconsTheLastOnKept() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoTheme { SettingsPage(workspace) } }
        onNodeWithText(SettingsSection.KEYBINDINGS.title).performClick()
        waitForIdle()
        val scopes = onAllNodes(hasTestTag(KEY_SCOPES)).fetchSemanticsNodes()
        assertEquals(workspace.commands.size, scopes.size, "one set of scopes a row")
        KeyScope.entries.forEach { scope ->
            assertEquals(workspace.commands.size, onAllNodes(hasContentDescription(scope.title)).fetchSemanticsNodes().size, scope.title)
        }
        onAllNodes(hasContentDescription(KeyScope.ALL.title)).onFirst().assertIsNotEnabled()
    }
}
