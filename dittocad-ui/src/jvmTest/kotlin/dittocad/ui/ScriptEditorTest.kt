package dittocad.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.isycat.compose.code.CodeThemes
import com.isycat.compose.code.colorOf
import dittocad.code.kotlin.KotlinScripts
import dittocad.model.document.CodeFeature
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The script editor (regression case 137): coloured by the code theme, its code from the top, suggestions at the caret. */
@OptIn(ExperimentalTestApi::class)
class ScriptEditorTest {
    private val scripts = KotlinScripts()
    private val oneDarkPro = runBlocking { CodeThemes.builtIn.single { it.label == "One Dark Pro" }.load() }

    @Test
    fun codeIsColouredAsTheThemeColoursKotlin() {
        val text = "val size by param(40.mm)\nif (size > 1.mm) volume(\"b\", box(size, size, size))"
        val coloured = coloursOf(text, scripts.tokens(text), oneDarkPro)
        fun colourAt(written: String) = coloured.first { it.second.first == text.indexOf(written) }.first.color
        assertEquals(colorOf("#c678dd"), colourAt("if"), "a control keyword")
        assertEquals(colorOf("#d19a66"), colourAt("40"), "a number")
        assertEquals(colorOf("#e5c07b"), colourAt("size"), "the script's parameter")
        assertEquals(colorOf("#61afef"), colourAt("box"), "a function called")
        assertEquals(colorOf("#98c379"), colourAt("\"b\""), "a string")
    }

    private val start = "val size by param(40.mm)\nvolume(\"b\", box("

    @Test
    fun theCodeStartsAtTheTopAndWhatIsTypedIsSuggested() = uiTest {
        var value by mutableStateOf(TextFieldValue(start, TextRange(start.length)))
        setContent {
            DittoTheme {
                ScriptEditor(value, { value = it }, scripts, emptyMap(), oneDarkPro, run = {}, Modifier.fillMaxWidth().height(220.dp))
            }
        }
        val field = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SCRIPT_EDITOR)))
        val box = onNodeWithTag(SCRIPT_EDITOR).fetchSemanticsNode().boundsInRoot
        val text = field.fetchSemanticsNode().boundsInRoot
        assertTrue(text.top - box.top < 8f, "the first line is at the top of the box: ${text.top - box.top} px")
        assertTrue(box.bottom - text.bottom < 8f, "and the code fills it to its foot, so a click there goes to the last line")
        value = value.copy(selection = TextRange(0))
        waitForIdle()
        field.performTouchInput { click(Offset(centerX, bottom - 2f)) }
        waitForIdle()
        assertEquals(TextRange(start.length), value.selection, "a click below the last line is a click on it")

        field.performTextInput("si")
        waitForIdle()
        onNode(hasText("size", substring = true) and hasAnyAncestor(hasTestTag(SCRIPT_SUGGESTIONS)), useUnmergedTree = true).assertExists()
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("${start}size", value.text, "Enter writes the suggestion chosen")
        assertEquals(value.text.length, value.selection.start)
    }

    /** Regression case 605: a script that cuts with no volume says so at its line, and Alt+Enter offers what mends it. */
    @Test
    fun aProblemIsMarkedAtItsLineAndAltEnterOffersItsFix() = uiTest {
        val source = "val pin = cylinder(5.mm, 30.mm).move(10.mm, 10.mm, -5.mm)\n"
        val (plate, _) = dittocad.model.document.Part().adding(
            "plate",
            dittocad.model.document.ExtrudeFeature(dittocad.model.document.ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm"),
        )
        val (part, id) = plate.adding("hole", CodeFeature(source, dittocad.model.document.Operation.Cut()))
        val session = Session(part, "code")
        session.view.select(Selection.Feature(id))
        setContent { DittoTheme { InspectorContent(session) } }
        waitForIdle()
        onNodeWithTag(CODE_PROBLEM).assertExists()
        onNodeWithTag(CODE_FIX).assertExists()
        val field = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SCRIPT_EDITOR)))
        field.requestFocus()
        field.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.Enter) } }
        waitForIdle()
        onNodeWithTag(CODE_FIXES).assertExists()
        assertEquals(source, (session.part.feature(id).definition as CodeFeature).source, "offered, not made")
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        waitForIdle()
        assertEquals(
            source.trimEnd() + "\npin\n",
            (session.part.feature(id).definition as CodeFeature).source,
            "ended with its name and run",
        )
        onNodeWithTag(CODE_PROBLEM).assertDoesNotExist()
    }

    @Test
    fun codeTypedAndNotRunIsKeptWhileTheSelectionMovesAway() = uiTest {
        val source = "val size by param(40.mm)\nvolume(\"b\", box(size, size, size))\n"
        val (part, id) = dittocad.model.document.Part().adding("b", dittocad.model.document.CodeFeature(source))
        val session = Session(part, "code")
        session.view.select(Selection.Feature(id))
        setContent { DittoTheme { InspectorContent(session) } }
        val field = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SCRIPT_EDITOR)))
        field.performTextInput("// later\n")
        waitForIdle()
        session.view.select(Selection.Empty)
        waitForIdle()
        session.view.select(Selection.Feature(id))
        waitForIdle()
        val shown = field.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
        assertTrue(shown.contains("// later"), "the code typed is there again: $shown")
        assertEquals(source, (session.part.feature(id).definition as dittocad.model.document.CodeFeature).source, "not run")
    }

    @Test
    fun ctrlBGoesToADeclarationAndShiftF6RenamesItWithEveryUse() = uiTest {
        val code = "val size by param(40.mm)\nvolume(\"b\", box(size, w, size))\n"
        val use = code.indexOf("box(size") + "box(".length + 1
        var value by mutableStateOf(TextFieldValue(code, TextRange(use)))
        var wentTo: String? = null
        setContent {
            DittoTheme {
                ScriptEditor(
                    value,
                    { value = it },
                    scripts,
                    mapOf("w" to dittocad.code.units.Quantity.length(5.0)),
                    oneDarkPro,
                    run = {},
                    Modifier.fillMaxWidth().height(220.dp),
                    toParameter = { wentTo = it },
                )
            }
        }
        val field = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SCRIPT_EDITOR)))
        field.requestFocus()
        waitForIdle()
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.B) } }
        waitForIdle()
        assertEquals(TextRange(4, 8), value.selection, "the declaration of size is selected")
        value = value.copy(selection = TextRange(code.indexOf(", w,") + 2))
        waitForIdle()
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.B) } }
        waitForIdle()
        assertEquals("w", wentTo, "a model parameter is gone to")
        value = value.copy(selection = TextRange(use))
        waitForIdle()
        field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F6) } }
        waitForIdle()
        onNode(hasText("3 places")).assertExists()
        val name = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SCRIPT_RENAME)))
        name.performTextReplacement("side")
        name.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(code.replace("size", "side"), value.text)
    }

    @Test
    fun theKeysEditAsAnIdesDoAndEachEditUndoes() = uiTest {
        var value by mutableStateOf(TextFieldValue("if (a) ", TextRange(7)))
        setContent {
            DittoTheme {
                ScriptEditor(value, { value = it }, scripts, emptyMap(), oneDarkPro, run = {}, Modifier.fillMaxWidth().height(220.dp))
            }
        }
        val field = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SCRIPT_EDITOR)))
        field.requestFocus()
        waitForIdle()
        field.performTextInput("{")
        waitForIdle()
        assertEquals("if (a) {}", value.text, "the brace pairs")
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("if (a) {\n    \n}", value.text, "Enter steps in, the closing brace on its own line")
        field.performTextInput("b")
        waitForIdle()
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Slash) } }
        waitForIdle()
        assertEquals("if (a) {\n    // b\n}", value.text)
        field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        waitForIdle()
        assertEquals("if (a) {\n// b\n}", value.text)
        field.performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        assertEquals("if (a) {\n// b    \n}", value.text, "Tab within a line steps to the next stop")
        field.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionUp) } }
        waitForIdle()
        assertEquals("// b    \nif (a) {\n}", value.text)
        val undone = listOf(
            "if (a) {\n// b    \n}",
            "if (a) {\n// b\n}",
            "if (a) {\n    // b\n}",
            "if (a) {\n    b\n}",
            "if (a) {\n    \n}",
            "if (a) {}",
            "if (a) ",
        )
        undone.forEach { expected ->
            field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
            waitForIdle()
            assertEquals(expected, value.text, "Ctrl+Z undoes one edit")
        }
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Y) } }
        waitForIdle()
        assertEquals("if (a) {}", value.text, "Ctrl+Y redoes it")
    }

    @Test
    fun altJAddsACaretAtEachNextPlaceAndTypingGoesInAtEvery() = uiTest {
        var value by mutableStateOf(TextFieldValue("val a = a + ab", TextRange(4)))
        setContent {
            DittoTheme {
                ScriptEditor(value, { value = it }, scripts, emptyMap(), oneDarkPro, run = {}, Modifier.fillMaxWidth().height(220.dp))
            }
        }
        val field = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SCRIPT_EDITOR)))
        field.requestFocus()
        waitForIdle()
        repeat(2) {
            field.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.J) } }
            waitForIdle()
        }
        assertEquals(TextRange(8, 9), value.selection, "the next a as a whole word, ab left alone")
        field.performTextInput("b")
        waitForIdle()
        assertEquals("val b = b + ab", value.text, "typed at both")
        field.performKeyInput { pressKey(Key.DirectionLeft) }
        field.performKeyInput { pressKey(Key.Backspace) }
        waitForIdle()
        assertEquals("valb =b + ab", value.text, "the caret moved and Backspace made at both")
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
        waitForIdle()
        assertEquals("val b = b + ab", value.text, "undone as one, leaving one caret")
        field.performTextInput("c")
        waitForIdle()
        assertEquals(1, value.text.count { it == 'c' }, "after Escape, one caret: ${value.text}")
    }

    /** A browser gives Alt and a letter to no key handler: the page hands them on, and the editor with the keyboard takes its own. */
    @Test
    fun altJHandedOnByThePageSelectsAsTheKeyDoes() = uiTest {
        var value by mutableStateOf(TextFieldValue("val a = a", TextRange(4)))
        setContent {
            DittoTheme {
                ScriptEditor(value, { value = it }, scripts, emptyMap(), oneDarkPro, run = {}, Modifier.fillMaxWidth().height(220.dp))
            }
        }
        assertTrue(!UndeliveredKeys.deliver("Alt+J"), "without the keyboard, the editor takes nothing")
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SCRIPT_EDITOR))).requestFocus()
        waitForIdle()
        assertTrue(UndeliveredKeys.deliver("Alt+J"))
        waitForIdle()
        assertEquals(TextRange(4, 5), value.selection)
        assertTrue(!UndeliveredKeys.deliver("Alt+K"), "keys not its own are left to others")
    }

    @Test
    fun cuttingWithSeveralCaretsTakesEachAndPastesAPieceAtEach() = uiTest {
        var value by mutableStateOf(TextFieldValue("val ab = ab", TextRange(4)))
        setContent {
            DittoTheme {
                ScriptEditor(value, { value = it }, scripts, emptyMap(), oneDarkPro, run = {}, Modifier.fillMaxWidth().height(220.dp))
            }
        }
        val field = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SCRIPT_EDITOR)))
        field.requestFocus()
        waitForIdle()
        repeat(2) {
            field.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.J) } }
            waitForIdle()
        }
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.X) } }
        waitForIdle()
        assertEquals("val  = ", value.text, "both cut")
        // What the clipboard holds, a line each, pasted back: a piece at each caret.
        field.performTextInput("ab\nab")
        waitForIdle()
        assertEquals("val ab = ab", value.text)
    }

    @Test
    fun theThemeIsChosenAndAnImportedOneIsKept() = runBlocking {
        val preferences = RunPreferences()
        val themes = CodeThemeChoice(preferences)
        assertEquals(CodeThemes.ISYCAT_ID, themes.chosen)
        themes.load()
        assertEquals("isycat", themes.theme?.name)
        val mine = """{ "name": "Mine", "type": "dark", "colors": { "editor.background": "#101010" }, "tokenColors": [] }"""
        themes.import("mine-color-theme.json", mine)
        assertEquals("imported:mine-color-theme.json", themes.chosen)
        val again = CodeThemeChoice(preferences)
        assertTrue(again.choices.any { it.id == "imported:mine-color-theme.json" }, "kept between runs")
        again.load()
        assertEquals(colorOf("#101010"), again.theme?.palette?.background)
        runCatching { themes.import("notes.txt", "not a theme at all") }
        assertEquals("imported:mine-color-theme.json", themes.chosen, "what is no theme is not kept")
    }
}
