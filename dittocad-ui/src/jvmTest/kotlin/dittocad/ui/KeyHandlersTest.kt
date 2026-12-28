package dittocad.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Keys reach what they do through the keymap (report 585): the window's one dispatcher, fields' own keys
 * ([valueKeys]), dialogs' ([dialogKeys]), and the few places where every key typed is the text itself. Any other raw
 * key handler, in a new file or one more in these, fails here: route it through the keymap, or, if it really is typing,
 * add it below with the reason.
 */
@OptIn(ExperimentalTestApi::class)
class KeyHandlersTest {
    @Test
    fun aDialogsKeysAreTheKeymapsApplyAndCancelAsBound() = uiTest {
        val done = mutableListOf<String>()
        val bound = mapOf(MoveCommands.TOOL_CANCEL to "Q", MoveCommands.TOOL_APPLY to "W")
        setContent {
            CompositionLocalProvider(LocalKeys provides bound::get) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                Box(
                    Modifier.size(100.dp).dialogKeys(bound::get, cancel = {
                        done += "cancel"
                    }, confirm = { done += "confirm" }).focusRequester(focus).focusable(),
                )
            }
        }
        waitForIdle()
        onRoot().performKeyInput {
            pressKey(Key.Escape)
            pressKey(Key.Enter)
            pressKey(Key.Q)
            pressKey(Key.W)
        }
        waitForIdle()
        assertEquals(listOf("cancel", "confirm"), done, "Escape and Enter rebound away do nothing; Q and W do")
    }

    private val allowed = mapOf(
        // The keyboard's home: shortcuts before what has the keyboard, then the keymap. And the bug report's layer, which
        // is over the window and hands the keys nothing in it took to the keymap, as the home does.
        "ui/DittoFrame.kt" to 3,
        // A menu's letters.
        "ui/App.kt" to 1,
        // Fields' Enter, Escape and the undo keys, the one path every value field takes.
        "ui/ValueKeys.kt" to 1,
        // Dialogs' and popups' keys, read from the keymap.
        "ui/DialogKeys.kt" to 1,
        // The code editor: what is typed is code, its keys its own.
        "ui/ScriptEditor.kt" to 1,
        // A size's field on the model: what is typed is the value; Delete takes out what it stands for.
        "ui/Dimensions.kt" to 1,
        // The same field while a sketch tool draws: Tab goes to the next size, Enter draws, Escape gives it back.
        "ui/SketchDrawingInput.kt" to 1,
        // The key recorder: every key pressed is the binding being recorded.
        // The one search box: Escape empties what is typed in it, then puts it away; every other key is the search.
        "ui/SettingsSearch.kt" to 1,
        // A field's focusing click: any key ends it; the key itself is left to the field, never taken.
        "ui/FocusClick.kt" to 1,
        // The file picker: its keys come before the field in it that has the keyboard, read from the keymap; a field keeps
        // only the keys it types and edits with.
        "ui/FilePickerView.kt" to 1,
        // The host's window, drawn for a check: the keys nothing in it took go on to the host, as its window hands them on.
        // dittoCAD's window on the host: every key pressed in it goes to the host's router, which hands it to the keymap.
        "desktop/DittoWindow.kt" to 1,
    )

    @Test
    fun noRawKeyHandlerOutsideTheKeymapsOwnPaths() {
        val roots = listOf(File("src"), File("../dittocad-desktop/src/main"))
        val found = roots.flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "kt" && "Test" !in it.path }.toList() }
            .associate { file -> file.invariantSeparatorsPath.substringAfter("kotlin/dittocad/") to handlersIn(file.readText()) }
            .filterValues { it > 0 }
        assertEquals(allowed.toSortedMap(), found.toSortedMap(), "raw key handlers by file")
    }

    private fun handlersIn(source: String): Int = source.lines().count { line ->
        val code = line.trim()
        !code.startsWith("import ") && !code.startsWith("//") && !code.startsWith("*") && HANDLER.containsMatchIn(code)
    }

    private companion object {
        val HANDLER = Regex("""\bon(Preview)?KeyEvent\b""")
    }
}
