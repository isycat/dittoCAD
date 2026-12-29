package dittocad.ui

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Report 640. While
 * a text field has the keyboard, every key that types, every key that edits text and AltGr (Ctrl+Alt on Windows) are
 * the field's; only Ctrl+Space, Ctrl+Tab, Ctrl+Shift+Tab and Escape still reach the window.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class TypedKeysTest {
    private val letters = listOf(
        Key.A, Key.B, Key.C, Key.D, Key.E, Key.F, Key.G, Key.H, Key.I, Key.J, Key.K, Key.L, Key.M,
        Key.N, Key.O, Key.P, Key.Q, Key.R, Key.S, Key.T, Key.U, Key.V, Key.W, Key.X, Key.Y, Key.Z,
    )
    private val digits = listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)
    private val symbols = listOf(
        Key.Minus, Key.Equals, Key.LeftBracket, Key.RightBracket, Key.Backslash, Key.Semicolon, Key.Apostrophe,
        Key.Comma, Key.Period, Key.Slash, Key.Grave, Key.Spacebar,
    )
    private val editing = listOf(
        Key.Backspace,
        Key.Delete,
        Key.DirectionLeft,
        Key.DirectionRight,
        Key.DirectionUp,
        Key.DirectionDown,
        Key.MoveHome,
        Key.MoveEnd,
    )

    /**
     * Every key a typist presses in a field: alone, with Shift, with Ctrl for the editing chords, with AltGr. Ctrl+Z and
     * Ctrl+Y in a value field undo and redo the model, as the owner chose (report 576): only [history] presses them.
     */
    private fun ComposeUiTest.typeEverything(field: SemanticsMatcher, history: Boolean = false) {
        onNode(field).performKeyInput {
            (letters + digits + symbols + editing).forEach { pressKey(it) }
            withKeyDown(Key.ShiftLeft) { (letters + digits + symbols + editing).forEach { pressKey(it) } }
            withKeyDown(Key.CtrlLeft) {
                (
                    listOf(Key.A, Key.C, Key.V, Key.X, Key.DirectionLeft, Key.DirectionRight) +
                        if (history) listOf(Key.Z, Key.Y) else emptyList()
                    ).forEach {
                    pressKey(it)
                }
            }
            // AltGr comes through as Ctrl+Alt on Windows: each is a character, never a command.
            withKeyDown(Key.CtrlLeft) { withKeyDown(Key.AltLeft) { (letters + digits + symbols + editing).forEach { pressKey(it) } } }
        }
        waitForIdle()
    }

    /** The title bar's command box, a button and no field. */
    private val commandBox = hasText("Search", substring = true) and !hasSetTextAction()

    private val palette = paletteField()

    private fun ComposeUiTest.fieldText(): String =
        onNode(palette).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

    private fun ComposeUiTest.ctrl(key: Key) {
        onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(key) } }
        waitForIdle()
    }

    @Test
    fun everyKeyTypedInThePaletteIsThePalettesAndCtrlSpaceAndEscapeStillWork() = uiTest {
        val session = Session(BracketModel.document(), BracketModel.TITLE)
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        ctrl(Key.Spacebar)
        assertTrue(workspace.paletteOpen, "Ctrl+Space opens the palette")
        val part = session.part
        val ran = workspace.commandsRun.toList()
        typeEverything(palette, history = true)
        assertEquals(ran, workspace.commandsRun.toList(), "no key typed into the palette ran a command")
        assertEquals(part, session.part, "nor changed the part")
        assertTrue(workspace.paletteOpen, "the palette is still open")
        onNode(palette).performTextInput("x")
        val typed = "Fillet 5 = r-2.5 [a/b]; é€@{}|~"
        onNode(palette).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.A) } }
        onNode(palette).performTextInput(typed)
        waitForIdle()
        assertTrue(fieldText().endsWith(typed), "the text arrives intact: '${fieldText()}'")
        assertEquals(ran, workspace.commandsRun.toList(), "and no command ran")
        repeat(2) {
            onNode(palette).performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
        }
        assertFalse(workspace.paletteOpen, "Escape clears it, then closes it")
        ctrl(Key.Spacebar)
        assertTrue(workspace.paletteOpen, "and Ctrl+Space opens it again")
    }

    /** The palette's search stands in a popup, whose typed keys the window hears as left over: none of them runs a command. */
    @Test
    fun aKeyThePaletteLeavesToTheWindowRunsNoCommand() {
        val session = Session(BracketModel.document(), BracketModel.TITLE)
        val workspace = Workspace(session)
        session.view.select(Selection.Body(session.evaluation.bodies.keys.first()))
        workspace.paletteOpen = true
        letters.forEach { handleKey(workspace, KeyEvent(it, KeyEventType.KeyDown)) }
        assertEquals(emptyList(), workspace.commandsRun.toList(), "typed into the palette")
        workspace.paletteOpen = false
        handleKey(workspace, KeyEvent(Key.S, KeyEventType.KeyDown))
        assertEquals(listOf(MoveCommands.SCALE), workspace.commandsRun.toList(), "the palette closed, S is Scale's again")
    }

    @Test
    fun theSettingsHideTheTitleBarCommandBoxAndCtrlSpaceStillOpensThePalette() = uiTest {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNode(commandBox).assertExists()
        workspace.interfaceSettings.chooseSearchBar(false)
        try {
            waitForIdle()
            onNode(commandBox).assertDoesNotExist()
            ctrl(Key.Spacebar)
            assertTrue(workspace.paletteOpen, "Ctrl+Space still opens the palette")
        } finally {
            // Every window of the process shows it, another test's too.
            workspace.interfaceSettings.chooseSearchBar(true)
        }
    }

    @Test
    fun everyKeyTypedInARenameIsTheFieldsAndChangesNothingElse() = uiTest {
        val session = Session(BracketModel.document(), BracketModel.TITLE)
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val element = session.part.elements.first()
        session.view.select(Selection.Element(element.id))
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.F2) }
        waitForIdle()
        assertEquals(Selection.Element(element.id), session.view.renaming, "F2 renames")
        val ran = workspace.commandsRun.toList()
        val part = session.part
        typeEverything(typedInto(ROW_RENAME))
        assertEquals(ran, workspace.commandsRun.toList(), "no key typed into the name ran a command")
        assertEquals(part, session.part, "nor changed the part")
        assertEquals(Selection.Element(element.id), session.view.selection, "and the selection is as it was")
    }

    /** Report 658. Escape closes the palette. */
    @Test
    fun escapeClearsThePaletteThenClosesIt() = uiTest {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        listOf<ComposeUiTest.() -> Unit>(
            {},
            { onNode(palette).performTextInput("fil") },
            {
                onNode(palette).performTextInput("e")
                onNode(palette).performKeyInput { pressKey(Key.DirectionDown) }
            },
        ).forEachIndexed { index, before ->
            ctrl(Key.Spacebar)
            assertTrue(workspace.paletteOpen, "open ($index)")
            before()
            waitForIdle()
            if (fieldText().isNotEmpty()) {
                onNode(palette).performKeyInput { pressKey(Key.Escape) }
                waitForIdle()
                assertEquals("", fieldText(), "Escape first clears what was typed ($index)")
            }
            onNode(palette).performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            assertFalse(workspace.paletteOpen, "Escape closed it ($index)")
        }
    }
}
