package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import com.isycat.compose.components.PaletteItem
import com.isycat.compose.components.paletteSearch
import com.isycat.compose.ditto.QuickSearch
import com.isycat.compose.ditto.SearchItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The brief: every command findable in the Ctrl+Space palette and in Shortcuts, by its own name or by what the trade
 * calls it, and every default key a letter of the command's own name, so it matches the label's language.
 */
@OptIn(ExperimentalTestApi::class)
class CommandWordsTest {
    private val commands = Commands.STANDARD

    @Test
    fun everyCommandWordsAreGivenForIsACommand() {
        val ids = commands.map { it.id }.toSet()
        assertEquals(emptySet(), wordedCommands - ids, "words for no command: an id renamed")
    }

    @Test
    fun whatOtherProgramsCallACommandFindsIt() = uiTest {
        val items = commands.map { SearchItem(it.title, keys = "", others = it.keywords, key = it.id) { } }
        setContent { DittoTheme { QuickSearch(items, onClose = {}, placeholder = Language.spoken.searchCommandsElementsAndParameters()) } }
        val titles = commands.associate { it.id to it.title }
        fun found(query: String): List<String> {
            onNode(paletteField()).performTextReplacement(query)
            waitForIdle()
            return onAllNodes(hasClickAction() and hasSetTextAction().not()).fetchSemanticsNodes().sortedBy { it.boundsInRoot.top }
                .mapNotNull { row -> row.config.getOrNull(SemanticsProperties.Text)?.first()?.text }
        }
        mapOf(
            "push pull" to Commands.PRESS_PULL,
            "replace face" to Commands.MAKE_COINCIDENT,
            "horizontal" to SketchCommands.constraintCommand(ConstraintKind.HORIZONTAL),
            "vertical" to SketchCommands.constraintCommand(ConstraintKind.HORIZONTAL),
            "zoom to fit" to Commands.FRAME_ALL,
            "break link" to Commands.UNLINK,
            "array" to Commands.PATTERN,
            "datum plane" to Commands.ADD_PLANE,
            "lathe" to SketchCommands.REVOLVE,
        ).forEach { (query, id) ->
            assertTrue(titles.getValue(id) in found(query).take(3), "\"$query\" finds $id among the first: ${found(query).take(3)}")
        }
        assertEquals(titles.getValue(Commands.FRAME_ALL), found("frame").first(), "a title matching ranks above a keyword")
    }

    @Test
    fun aKeywordTypedInThePaletteRunsItsCommand() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences = RunPreferences())
        setContent { DittoScreen(workspace) }
        workspace.paletteOpen = true
        waitForIdle()
        onNode(paletteField()).performTextInput("zoom to fit")
        onNode(paletteField()).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf(Commands.FRAME_ALL), workspace.recentCommands.ids)
    }

    /** A letter key matches the command's name as shown; X for Construction is CAD's convention everywhere. */
    @Test
    fun everyDefaultLetterKeyIsALetterOfItsCommandsName() {
        val titles = commands.associate { it.id to it.title }
        val wrong = CadKeys.DEFAULTS.mapNotNull { (id, keys) ->
            val letter = keys.removePrefix("Shift+").takeIf { it.length == 1 && it[0].isLetter() } ?: return@mapNotNull null
            val title = titles.getValue(id)
            "$keys for $title".takeIf { id != SketchCommands.CONSTRUCTION && !title.contains(letter, ignoreCase = true) }
        }
        assertEquals(emptyList(), wrong)
    }

    /** Two rows of one name in one menu are told apart by what each acts on, in the palette and in Shortcuts. */
    @Test
    fun noTwoCommandsOfOneMenuShareAName() {
        val shared = commands.groupBy { it.category to it.listed() }.filterValues { it.size > 1 }.keys
        assertEquals(emptySet(), shared)
    }
}
