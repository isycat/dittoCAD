package dittocad.ui

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.deleteRecursively
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The file picker's keys, as each system's file dialogs have them and as the keymap binds them: what goes up, back and
 * forward, what reaches the location, which keys a text field keeps, the underlined letters, Tab and F6, Enter and
 * Escape, and that every action is a command in its own scope.
 */
@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class FilePickerKeysTest {
    private val root: Path = Files.createTempDirectory("picker-keys").toRealPath()
    private val step = FileType("STEP files", listOf("step"))

    init {
        root.resolve("parts/old").createDirectories()
        root.resolve("parts/bracket.step").createFile()
        root.resolve("parts/lid.step").createFile()
    }

    @AfterTest
    fun cleanUp() = root.deleteRecursively()

    private fun keysOn(os: HostOs): (String) -> String? {
        val keys =
            PickerAction.entries.associate { it.id to it.keysOn(os) } +
                mapOf(MoveCommands.TOOL_APPLY to "Enter", MoveCommands.TOOL_CANCEL to "Escape")
        return keys::get
    }

    /** Opens a picker for [mode] in the parts folder, read, and runs [test] while it asks; returns what it answered. */
    private fun asking(
        mode: PickerMode,
        os: HostOs = HostOs.WINDOWS,
        name: String = "",
        test: suspend FilePicker.(FilePicker.Asking) -> Unit,
    ): Path? = runBlocking {
        val picker = FilePicker({ emptyList() }, os, Dispatchers.Unconfined)
        val answer: Deferred<Path?> = async { picker.ask(PickerRequest("t", mode, listOf(step), name, root.resolve("parts"))) }
        while (!picker.showing) yield()
        val now = checkNotNull(picker.asking)
        now.browser.load()
        picker.test(now)
        yield()
        if (picker.showing) picker.cancel()
        answer.await()
    }

    private fun FilePicker.press(os: HostOs, vararg keys: String) = keys.forEach { key(it, keysOn(os)) }

    @Test
    fun everySystemStartsWithItsOwnKeys() {
        assertEquals("Backspace, Alt+Up", PickerAction.UP.keysOn(HostOs.WINDOWS))
        assertEquals("Ctrl+L, Alt+D", PickerAction.LOCATION.keysOn(HostOs.WINDOWS))
        assertEquals("Ctrl+L", PickerAction.LOCATION.keysOn(HostOs.LINUX))
        assertEquals("Backspace, Alt+Up", PickerAction.UP.keysOn(HostOs.LINUX))
        assertEquals("Cmd+Up", PickerAction.UP.keysOn(HostOs.MAC))
        assertEquals("Cmd+[", PickerAction.BACK.keysOn(HostOs.MAC))
        assertEquals("Cmd+Shift+G", PickerAction.LOCATION.keysOn(HostOs.MAC))
        assertEquals("Alt+", PickerAction.mnemonicModifier(HostOs.LINUX))
        assertEquals("Cmd+", PickerAction.mnemonicModifier(HostOs.MAC))
        PickerAction.entries.forEach { action -> HostOs.entries.forEach { os -> assertTrue(action.keysOn(os).isNotEmpty()) } }
    }

    @Test
    fun theActionsAreCommandsWhoseKeysActInThePickerAlone() {
        PickerAction.entries.forEach { action ->
            assertTrue(Commands.STANDARD.any { it.id == action.id }, "${action.id} is a command")
            assertEquals(setOf(KeyScope.FILE_PICKER), defaultScopesOf(action.id))
            assertEquals(action.keysOn(HOST_OS), CadKeys.DEFAULTS[action.id])
        }
        val keymap = CadKeys()
        assertEquals(
            PickerAction.UP.id,
            keymap.commandFor("Alt+Up", setOf(KeyScope.FILE_PICKER, KeyScope.ALL)).takeIf { HOST_OS != HostOs.MAC } ?: PickerAction.UP.id,
        )
        assertEquals(
            RowCommands.MOVE_UP,
            keymap.commandFor("Alt+Up", setOf(KeyScope.ALL)),
            "outside the picker Alt+Up keeps its own command",
        )
    }

    @Test
    fun backspaceGoesUpFromTheListButDeletesInTheName() {
        asking(PickerMode.SAVE, name = "x") { now ->
            assertEquals(PickerArea.NAME, now.area, "saving, the name has the keyboard first")
            assertFalse(key("Backspace", keysOn(HostOs.WINDOWS)), "the name field keeps Backspace")
            assertEquals(root.resolve("parts"), now.browser.folder)
            assertFalse(key("Ctrl+Backspace", keysOn(HostOs.WINDOWS)), "Ctrl+Backspace deletes a word in the field")
            now.moveTo(PickerArea.LIST)
            assertTrue(key("Backspace", keysOn(HostOs.WINDOWS)))
            assertEquals(root, now.browser.folder)
        }
    }

    @Test
    fun backspaceInAnEmptySearchGoesUpAndInATypedOneDeletes() {
        asking(PickerMode.OPEN) { now ->
            assertEquals(PickerArea.SEARCH, now.area, "opening, the search has the keyboard first")
            now.browser.search("br")
            assertFalse(key("Backspace", keysOn(HostOs.WINDOWS)))
            now.browser.search("")
            assertTrue(key("Backspace", keysOn(HostOs.WINDOWS)))
            assertEquals(root, now.browser.folder)
        }
    }

    @Test
    fun altArrowsGoUpBackAndForward() {
        asking(PickerMode.OPEN) { now ->
            press(HostOs.WINDOWS, "Alt+Up")
            assertEquals(root, now.browser.folder)
            press(HostOs.WINDOWS, "Alt+Left")
            assertEquals(root.resolve("parts"), now.browser.folder)
            press(HostOs.WINDOWS, "Alt+Right")
            assertEquals(root, now.browser.folder)
        }
    }

    @Test
    fun macOsGoesUpWithCmdUp() {
        asking(PickerMode.OPEN, HostOs.MAC) { now ->
            assertFalse(key("Alt+Up", keysOn(HostOs.MAC)))
            press(HostOs.MAC, "Cmd+Up")
            assertEquals(root, now.browser.folder)
        }
    }

    @Test
    fun ctrlLAndAltDReachTheLocationAndEnterTakesWhatIsTyped() {
        asking(PickerMode.OPEN) { now ->
            press(HostOs.WINDOWS, "Ctrl+L")
            assertTrue(now.editingLocation)
            assertEquals(root.resolve("parts").toString(), now.locationText)
            val all = androidx.compose.ui.text.TextRange(0, now.locationText.length)
            assertEquals(all, now.location.selection, "all of it selected, so typing or pasting replaces it")
            press(HostOs.WINDOWS, "Escape")
            assertFalse(now.editingLocation, "Escape leaves the location first, the picker still open")
            assertTrue(showing)
            press(HostOs.WINDOWS, "Alt+D")
            now.locationText = root.resolve("parts/old").toString()
            assertFalse(key("Home", keysOn(HostOs.WINDOWS)), "the location keeps the keys it edits with")
            press(HostOs.WINDOWS, "Enter")
            yield()
            assertEquals(root.resolve("parts/old"), now.browser.folder)
            assertFalse(now.editingLocation)
        }
    }

    @Test
    fun aPastedFileLocationIsChosen() {
        val chosen = asking(PickerMode.OPEN) { now ->
            press(HostOs.WINDOWS, "Ctrl+L")
            now.locationText = root.resolve("parts/lid.step").toString()
            press(HostOs.WINDOWS, "Enter")
        }
        assertEquals(root.resolve("parts/lid.step"), chosen)
    }

    @Test
    fun arrowsHomeEndAndEnterOpenARow() {
        val chosen = asking(PickerMode.OPEN) { now ->
            now.moveTo(PickerArea.LIST)
            press(HostOs.WINDOWS, "Down")
            assertEquals("old", now.browser.selected?.name)
            press(HostOs.WINDOWS, "End")
            assertEquals("lid.step", now.browser.selected?.name)
            press(HostOs.WINDOWS, "Home", "Down", "Enter")
        }
        assertEquals(root.resolve("parts/bracket.step"), chosen)
    }

    /** A key press the picker takes types nothing in its field, so it leaves those that type and keeps all others. */
    @Test
    fun onlyWhatAFieldIsTypedWithIsLeftToIt() {
        asking(PickerMode.SAVE, name = "plate.step") { now ->
            for (area in listOf(PickerArea.NAME, PickerArea.LOCATION, PickerArea.SEARCH)) {
                now.moveTo(area)
                for (typed in listOf("P", "Shift+P", "5", "-", "+", "Shift++", "Space", "Ctrl+Alt+Q")) {
                    assertFalse(keeps(typed, keysOn(HostOs.WINDOWS)), "$typed is typed in $area")
                }
                for (chord in listOf("Ctrl+Z", "Ctrl+P", "Alt+J", "Enter".takeIf { area == PickerArea.LOCATION } ?: "Ctrl+Tab")) {
                    assertTrue(keeps(chord, keysOn(HostOs.WINDOWS)), "$chord reaches nothing behind the picker from $area")
                }
            }
            now.moveTo(PickerArea.BUTTONS)
            assertTrue(keeps("P", keysOn(HostOs.WINDOWS)), "with no field typed in, a letter reaches nothing behind")
        }
    }

    @Test
    fun typingInTheListSearchesTheFolder() {
        asking(PickerMode.OPEN) { now ->
            now.moveTo(PickerArea.LIST)
            press(HostOs.WINDOWS, "L")
            assertEquals("l", now.browser.query)
            assertFalse(key("I", keysOn(HostOs.WINDOWS)), "the search, with the keyboard now, types what follows")
            assertEquals(PickerArea.SEARCH, now.area)
            assertEquals("old", now.browser.selected?.name, "the first found is selected, so Enter takes it")
        }
    }

    @Test
    fun theMainButtonsUnderlinedLetterSaves() {
        val chosen = asking(PickerMode.SAVE, name = "plate") { now ->
            assertEquals(listOf("Save" to 0, "Name" to 0), now.mnemonics)
            now.moveTo(PickerArea.LIST)
            press(HostOs.WINDOWS, "Alt+N")
            assertEquals(PickerArea.NAME, now.area, "Alt+N reaches the name")
            assertEquals(androidx.compose.ui.text.TextRange(0, "plate".length), now.nameSelection, "the name selected, its extension kept")
            press(HostOs.WINDOWS, "Alt+S")
        }
        assertEquals(root.resolve("parts/plate.step"), chosen)
    }

    @Test
    fun openingTheUnderlinedLetterIsO() {
        val chosen = asking(PickerMode.OPEN) { now ->
            now.moveTo(PickerArea.LIST)
            press(HostOs.WINDOWS, "Down", "Down", "Alt+O")
        }
        assertEquals(root.resolve("parts/bracket.step"), chosen)
    }

    @Test
    fun savingOverAFileAsksAndEscapeKeepsIt() {
        val chosen = asking(PickerMode.SAVE, name = "lid") { now ->
            press(HostOs.WINDOWS, "Enter")
            yield()
            assertEquals(root.resolve("parts/lid.step"), now.browser.choice.replacing)
            assertTrue(key("Q", keysOn(HostOs.WINDOWS)), "the question takes every key while it is asked")
            press(HostOs.WINDOWS, "Escape")
            assertNull(now.browser.choice.replacing)
            assertTrue(showing, "the picker is still open")
            press(HostOs.WINDOWS, "Enter")
            yield()
            press(HostOs.WINDOWS, "R")
        }
        assertEquals(root.resolve("parts/lid.step"), chosen)
    }

    @Test
    fun tabAndF6MoveBetweenTheAreasInOrder() {
        asking(PickerMode.SAVE, name = "x") { now ->
            assertEquals(
                listOf(PickerArea.PLACES, PickerArea.LOCATION, PickerArea.SEARCH, PickerArea.LIST, PickerArea.NAME, PickerArea.BUTTONS),
                now.areas,
            )
            press(HostOs.WINDOWS, "Tab")
            assertEquals(PickerArea.BUTTONS, now.area)
            press(HostOs.WINDOWS, "F6")
            assertEquals(PickerArea.PLACES, now.area)
            press(HostOs.WINDOWS, "F6")
            assertEquals(PickerArea.LOCATION, now.area)
            assertTrue(now.editingLocation)
            press(HostOs.WINDOWS, "Shift+Tab", "Shift+F6")
            assertEquals(PickerArea.BUTTONS, now.area)
            assertFalse(now.editingLocation)
        }
        asking(PickerMode.OPEN) { now -> assertFalse(PickerArea.NAME in now.areas, "opening has no name") }
    }

    @Test
    fun theButtonsAreReachedByKeys() {
        val chosen = asking(PickerMode.SAVE, name = "x") { now ->
            press(HostOs.WINDOWS, "Tab")
            assertEquals(PickerButton.CONFIRM, now.button)
            press(HostOs.WINDOWS, "Left", "Enter")
        }
        assertNull(chosen, "Cancel pressed by Enter")
    }

    @Test
    fun escapeClearsTheSearchThenCancels() {
        val chosen = asking(PickerMode.OPEN) { now ->
            now.browser.search("lid")
            press(HostOs.WINDOWS, "Escape")
            assertEquals("", now.browser.query)
            assertTrue(showing)
            press(HostOs.WINDOWS, "Escape")
            yield()
            assertFalse(showing)
        }
        assertNull(chosen)
    }

    @Test
    fun reboundApplyAndCancelAreTheKeysHereToo() {
        asking(PickerMode.OPEN) { now ->
            val keys = mapOf(MoveCommands.TOOL_CANCEL to "Q")
            now.moveTo(PickerArea.LIST)
            key("Q", keys::get)
            yield()
            assertFalse(showing)
        }
    }

    @Test
    fun theSidesPlacesAreReachedAndOpenedByKeys() = runBlocking {
        val places =
            listOf(
                PlaceGroup(
                    "Places",
                    listOf(FilePlace("Home", root, PlaceKind.HOME), FilePlace("Old", root.resolve("parts/old"), PlaceKind.DOCUMENTS)),
                ),
            )
        val picker = FilePicker({ places }, HostOs.WINDOWS, Dispatchers.Unconfined)
        val answer = async { picker.ask(PickerRequest("t", PickerMode.OPEN, start = root.resolve("parts"))) }
        while (!picker.showing) yield()
        val now = checkNotNull(picker.asking)
        picker.press(HostOs.WINDOWS, "Shift+Tab", "Shift+Tab")
        assertEquals(PickerArea.PLACES, now.area)
        picker.press(HostOs.WINDOWS, "Down", "Enter")
        yield()
        assertEquals(root.resolve("parts/old"), now.browser.folder)
        assertEquals(PickerArea.LIST, now.area)
        picker.cancel()
        assertNull(answer.await())
    }
}
