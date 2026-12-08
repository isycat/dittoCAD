package dittocad.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Keys act where their scope says (report 366): a sketch's own commands in a sketch, the rest everywhere; the same keys
 * bound in both run the sketch's in a sketch and the other elsewhere, and conflict only where their scopes meet.
 */
@OptIn(ExperimentalTestApi::class)
class KeyScopeTest {
    private val dimension = SketchCommands.constraintCommand(ConstraintKind.DIMENSION)

    @Test
    fun aSketchsCommandsActInASketchAndTheRestEverywhere() {
        val keymap = CadKeys()
        assertEquals(setOf(KeyScope.SKETCH), keymap.scopesOf(dimension))
        assertEquals(setOf(KeyScope.ALL), keymap.scopesOf(Commands.FRAME_ALL))
        assertEquals(setOf(KeyScope.ALL), keymap.scopesOf(SketchCommands.NEW_SKETCH), "a sketch is made from outside one")
        assertEquals(dimension, keymap.commandFor("D", setOf(KeyScope.SKETCH, KeyScope.ALL)))
        assertNull(keymap.commandFor("D", setOf(KeyScope.ALL)), "outside a sketch D runs nothing")
    }

    @Test
    fun theSameKeysRunTheSketchsCommandInASketchAndTheOtherElsewhere() {
        val preferences = RunPreferences()
        val keymap = CadKeys(preferences)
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
        val keymap = CadKeys(preferences)
        keymap.bind(Commands.FRAME_ALL, "D")
        keymap.scope(Commands.FRAME_ALL, setOf(KeyScope.SKETCH, KeyScope.ALL))
        assertNull(keymap.keysFor(dimension), "in a sketch too, it takes D from Dimension")
        assertEquals(Commands.FRAME_ALL, keymap.commandFor("D", setOf(KeyScope.SKETCH)))
        val next = CadKeys(preferences)
        assertEquals(setOf(KeyScope.SKETCH, KeyScope.ALL), next.scopesOf(Commands.FRAME_ALL), "kept for the next run")
        next.reset(Commands.FRAME_ALL)
        next.reset(dimension)
        assertEquals(setOf(KeyScope.ALL), next.scopesOf(Commands.FRAME_ALL))
        assertEquals("D", next.keysFor(dimension))
        assertTrue(
            "scope.${CadKeys.CONTEXT.id}/${Commands.FRAME_ALL}" !in preferences["keymap"].orEmpty(),
            "nothing kept where it is the command's own",
        )
    }

    @Test
    fun eachKeyRowShowsItsScopesAsTogglesItsOwnFirstAndOneAlwaysOn() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoTheme { SettingsPage(workspace) } }
        onNodeWithText(SettingsSection.KEYBINDINGS.title).performClick()
        waitForIdle()
        val frameAll = "${CadKeys.CONTEXT.id}/${Commands.FRAME_ALL}"
        val toggles = onAllNodes(hasTestTagStarting("scope $frameAll "), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(KeyScope.entries.size, toggles.size, "one toggle a scope")
        onNode(hasTestTag("scope $frameAll ${KeyScope.SKETCH.host.id}")).performScrollTo().performClick()
        assertEquals(setOf(KeyScope.SKETCH, KeyScope.ALL), workspace.keymap.scopesOf(Commands.FRAME_ALL))
        onNode(hasTestTag("scope $frameAll ${KeyScope.SKETCH.host.id}")).performClick()
        onNode(hasTestTag("scope $frameAll ${KeyScope.ALL.host.id}")).performClick()
        assertEquals(setOf(KeyScope.ALL), workspace.keymap.scopesOf(Commands.FRAME_ALL), "the last on stays on")
    }

    private fun hasTestTagStarting(prefix: String) = SemanticsMatcher("test tag starting $prefix") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
    }
}
