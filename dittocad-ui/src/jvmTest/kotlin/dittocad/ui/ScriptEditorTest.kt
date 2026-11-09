package dittocad.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.isycat.compose.code.CodeThemes
import com.isycat.compose.code.colorOf
import dittocad.code.kotlin.KotlinScripts
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The script editor (owner report 137): coloured by the code theme, its code from the top, suggestions at the caret. */
@OptIn(ExperimentalTestApi::class)
class ScriptEditorTest {
    private val scripts = KotlinScripts()
    private val nightFlat = runBlocking { CodeThemes.builtIn.first().load() }

    @Test
    fun codeIsColouredAsTheThemeColoursKotlin() {
        val text = "val size by param(40.mm)\nif (size > 1.mm) volume(\"b\", box(size, size, size))"
        val coloured = Highlighting(scripts.tokens(text), nightFlat).filter(AnnotatedString(text)).text
        fun colourAt(written: String) = coloured.spanStyles.first { it.start == text.indexOf(written) }.item.color
        assertEquals(colorOf("#c678dd"), colourAt("if"), "a control keyword")
        assertEquals(colorOf("#d19a66"), colourAt("40"), "a number")
        assertEquals(colorOf("#e5c07b"), colourAt("size"), "the script's parameter")
        assertEquals(colorOf("#61afef"), colourAt("box"), "a function called")
        assertEquals(colorOf("#98c379"), colourAt("\"b\""), "a string")
        assertEquals(text, coloured.text, "the same text, so the caret maps one to one")
    }

    private val start = "val size by param(40.mm)\nvolume(\"b\", box("

    @Test
    fun theCodeStartsAtTheTopAndWhatIsTypedIsSuggested() = runComposeUiTest {
        var value by mutableStateOf(TextFieldValue(start, TextRange(start.length)))
        setContent {
            DittoTheme {
                ScriptEditor(value, { value = it }, scripts, emptyMap(), nightFlat, run = {}, Modifier.fillMaxWidth().height(220.dp))
            }
        }
        val field = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SCRIPT_EDITOR)))
        val box = onNodeWithTag(SCRIPT_EDITOR).fetchSemanticsNode().boundsInRoot
        val text = field.fetchSemanticsNode().boundsInRoot
        val gap = (text.top - box.top) / density.density
        assertTrue(abs(gap - 6f) < 1f, "the first line is at the top of the box, 6 dp in: $gap dp")

        field.performTextInput("si")
        waitForIdle()
        onNodeWithTag("$SCRIPT_SUGGESTIONS:size").assertExistsUnmerged()
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("${start}size", value.text, "Enter writes the suggestion chosen")
        assertEquals(value.text.length, value.selection.start)
    }

    @Test
    fun codeTypedAndNotRunIsKeptWhileTheSelectionMovesAway() = runComposeUiTest {
        val source = "val size by param(40.mm)\nvolume(\"b\", box(size, size, size))\n"
        val (part, id) = dittocad.model.document.Part().adding("b", dittocad.model.document.FeatureDefinition.Code(source))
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
        assertEquals(source, (session.part.feature(id).definition as dittocad.model.document.FeatureDefinition.Code).source, "not run")
    }

    @Test
    fun ctrlBGoesToADeclarationAndShiftF6RenamesItWithEveryUse() = runComposeUiTest {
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
                    nightFlat,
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
        onNodeWithTag(SCRIPT_RENAME).performTextReplacement("side")
        onNodeWithTag(SCRIPT_RENAME).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(code.replace("size", "side"), value.text)
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertExistsUnmerged() = assertTrue(
        runCatching { fetchSemanticsNode() }.isSuccess,
        "the suggestion is listed",
    )

    @Test
    fun theThemeIsChosenAndAnImportedOneIsKept() = runBlocking {
        val preferences = RunPreferences()
        val themes = CodeThemeChoice(preferences)
        assertEquals(CodeThemes.DEFAULT_ID, themes.chosen)
        themes.load()
        assertEquals("One Dark Pro Night Flat", themes.theme?.name)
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
