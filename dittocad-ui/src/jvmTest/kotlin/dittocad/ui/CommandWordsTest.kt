package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import com.isycat.compose.components.COMMAND_PALETTE_FIELD
import com.isycat.compose.components.PaletteItem
import com.isycat.compose.components.paletteSearch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The brief: every command findable in the Ctrl+Space palette and in Shortcuts, by its own name or by what the trade calls it, and every default key a letter of the command's own name, so it matches the label's language.
 */
@OptIn(ExperimentalTestApi::class)
class CommandWordsTest {
    private val commands = Commands.STANDARD

    private fun found(query: String): List<String> {
        val items = commands.map { command -> PaletteItem(command.title, keywords = command.keywords) { } to command.id }
        val byItem = items.toMap()
        return paletteSearch(items.map { it.first }, query).map { byItem.getValue(it) }
    }

    @Test
    fun everyCommandWordsAreGivenForIsACommand() {
        val ids = commands.map { it.id }.toSet()
        assertEquals(emptySet(), wordedCommands - ids, "words for no command: an id renamed")
    }

    @Test
    fun whatOtherProgramsCallACommandFindsIt() {
        mapOf(
            "push pull" to Commands.PRESS_PULL,
            "replace face" to Commands.MAKE_COINCIDENT,
            "horizontal" to SketchCommands.constraintCommand(ConstraintKind.HORIZONTAL),
            "vertical" to SketchCommands.constraintCommand(ConstraintKind.VERTICAL),
            "zoom to fit" to Commands.FRAME_ALL,
            "break link" to Commands.UNLINK,
            "array" to Commands.PATTERN,
            "datum plane" to Commands.ADD_PLANE,
            "lathe" to SketchCommands.REVOLVE,
        ).forEach { (query, id) -> assertTrue(id in found(query).take(3), "\"$query\" finds $id among the first: ${found(query).take(3)}") }
        assertEquals(Commands.FRAME_ALL, found("frame").first(), "a title matching ranks above a keyword")
    }

    @Test
    fun aKeywordTypedInThePaletteRunsItsCommand() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences = RunPreferences())
        setContent { DittoScreen(workspace) }
        workspace.paletteOpen = true
        waitForIdle()
        onNodeWithTag(COMMAND_PALETTE_FIELD).performTextInput("zoom to fit")
        onNodeWithTag(COMMAND_PALETTE_FIELD).performKeyInput { pressKey(Key.Enter) }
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
