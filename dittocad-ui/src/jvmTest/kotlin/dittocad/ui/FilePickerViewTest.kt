package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.scene.ComposeScene
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import java.awt.Component
import java.awt.event.InputEvent
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.deleteRecursively
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import java.awt.event.KeyEvent as AwtKey

/** The file picker drawn as the window draws it: its rows, places and foot show, and keys reach it as they are pressed. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class, kotlin.io.path.ExperimentalPathApi::class)
class FilePickerViewTest {
    private val popups = OpenPopups()
    private val root: Path = Files.createTempDirectory("picker-view").toRealPath()

    init {
        root.resolve("parts/old").createDirectories()
        root.resolve("parts/lid.step").createFile()
    }

    @AfterTest
    fun cleanUp() = root.deleteRecursively()

    @Test
    fun savingShowsTheFolderAndAltSSavesWhatIsNamed() = uiTest {
        val (_, answer) = shown(root.resolve("parts"))
        onNodeWithTag(FILE_PICKER).assertIsDisplayed()
        onNodeWithTag(FILE_PICKER_ROW + "lid.step").assertIsDisplayed()
        onNodeWithTag(FILE_PICKER_PLACE + "Home").assertIsDisplayed()
        onNodeWithTag(FILE_PICKER_NAME).assertIsDisplayed()
        onRoot().performKeyInput {
            keyDown(Key.AltLeft)
            pressKey(Key.S)
            keyUp(Key.AltLeft)
        }
        settleUntil("the picker answered") { answer().isCompleted }
        assertEquals(root.resolve("parts/plate.step"), answer().await())
    }

    /**
     * Keys pressed straight after Ctrl+L, before the window draws again, reach the location it opened, as the system
     * hands them over (pressed, typed, let go): none goes to the name that had the keyboard, and Enter opens what was
     * typed; the name typed straight after Alt+N replaces it. The window is not drawn between the keys, as when keys come
     * faster than frames.
     */
    @Test
    fun keysTypedStraightAfterCtrlLAndAltNReachWhereTheyMoved() = uiTest {
        val (picker, _) = shown(root)
        val scene = (this as SkikoComposeUiTest).scene
        runOnUiThread {
            scene.press(popups, AwtKey.VK_L, InputEvent.CTRL_DOWN_MASK)
            "parts".forEach { scene.type(popups, it) }
            scene.press(popups, AwtKey.VK_ENTER, 0, '\n')
        }
        val parts = root.resolve("parts")
        settleUntil("the typed location opening") { picker.asking?.browser?.let { it.folder == parts && !it.loading } == true }
        assertEquals("plate.step", picker.asking?.browser?.name, "the name kept as it was")
        runOnUiThread {
            scene.press(popups, AwtKey.VK_N, InputEvent.ALT_DOWN_MASK)
            "lid".forEach { scene.type(popups, it) }
        }
        waitForIdle()
        assertEquals("lid.step", picker.asking?.browser?.name, "the name typed over straight after Alt+N, its extension kept")
    }

    /** Choosing a type with a longer or a shorter name moves nothing: the name keeps its width (layout never shifts). */
    @Test
    fun choosingAnotherTypeMovesNothing() = uiTest {
        val (picker, _) = shown(root.resolve("parts"), listOf(STEP, LONG))
        val before = onNodeWithTag(FILE_PICKER_NAME).fetchSemanticsNode().size
        listOf(LONG, null, STEP).forEach { type ->
            runOnUiThread { checkNotNull(picker.asking).browser.choose(type) }
            waitForIdle()
            assertEquals(before, onNodeWithTag(FILE_PICKER_NAME).fetchSemanticsNode().size, "the name with ${type?.label} chosen")
        }
    }

    @Test
    fun noProblemShowsNoErrorBannerAndShowingOneNeverMovesTheFoot() = uiTest {
        val (picker, _) = shown(root.resolve("parts"))
        onNodeWithTag(FILE_PICKER_PROBLEM).assertDoesNotExist()
        onNodeWithTag(FILE_PICKER_GIT_TOGGLE).assertDoesNotExist()
        val nameTop = onNodeWithTag(FILE_PICKER_NAME).getBoundsInRoot().top
        runOnUiThread { checkNotNull(picker.asking).browser.problem = "A name is needed" }
        waitForIdle()
        onNodeWithTag(FILE_PICKER_PROBLEM).assertIsDisplayed()
        assertEquals(nameTop, onNodeWithTag(FILE_PICKER_NAME).getBoundsInRoot().top, "foot never shifts when a problem shows")
        onNodeWithContentDescription(Language.spoken.pickerDismiss()).performClick()
        waitForIdle()
        onNodeWithTag(FILE_PICKER_PROBLEM).assertDoesNotExist()
    }

    @Test
    fun saveAsProjectGitToggleRevealsRemoteUrlAndNormalizesHttpsLink() = uiTest {
        val (picker, answer) = shown(root.resolve("parts"), listOf(PROJECT), name = "project.dittocad", offerGit = true)
        onNodeWithTag(FILE_PICKER_GIT_TOGGLE).assertIsDisplayed()
        onNodeWithTag(FILE_PICKER_GIT_SETTINGS).assertDoesNotExist()
        onNodeWithTag(FILE_PICKER_GIT_TOGGLE).performClick()
        waitForIdle()
        onNodeWithTag(FILE_PICKER_GIT_SETTINGS).assertIsDisplayed()
        onNodeWithTag(FILE_PICKER_GIT_URL).performTextReplacement("not a url")
        onNodeWithTag(FILE_PICKER_CONFIRM).performClick()
        waitForIdle()
        onNodeWithTag(FILE_PICKER_PROBLEM).assertIsDisplayed()
        assertEquals(false, answer().isCompleted, "invalid git URL blocks saving")

        onNodeWithTag(FILE_PICKER_GIT_URL).performTextReplacement("https://github.com/isycat/cat-handle")
        waitForIdle()
        onNodeWithTag(FILE_PICKER_PROBLEM).assertDoesNotExist()
        onNodeWithTag(FILE_PICKER_CONFIRM).performClick()
        settleUntil("the project picker answered") { answer().isCompleted }
        assertEquals(root.resolve("parts/project.dittocad"), answer().await())
        assertEquals(ProjectGitSetup("https://github.com/isycat/cat-handle.git"), picker.lastGitSetup)
    }

    /** The picker asking to save a file named [name], opened in [start], drawn as the window draws it. */
    private fun ComposeUiTest.shown(
        start: Path,
        types: List<FileType> = listOf(STEP),
        name: String = "plate",
        offerGit: Boolean = false,
    ): Pair<FilePicker, () -> Deferred<Path?>> {
        val places = listOf(PlaceGroup("Places", listOf(FilePlace("Home", root, PlaceKind.HOME))))
        val picker = FilePicker({ places }, HostOs.WINDOWS)
        val keys = PickerAction.entries.associate { it.id to it.keysOn(HostOs.WINDOWS) }
        var answer: Deferred<Path?>? = null
        setContent {
            val scope = rememberCoroutineScope()
            if (answer == null) {
                val request = PickerRequest("Save as", PickerMode.SAVE, types, name, start, offerGit = offerGit)
                answer = scope.async { picker.ask(request) }
            }
            DittoTheme {
                CompositionLocalProvider(LocalKeys provides keys::get, LocalPopups provides popups) {
                    Box(Modifier.size(1000.dp, 700.dp)) { FilePickerView(picker) }
                }
            }
        }
        settleUntil("the picker showing its folder") { picker.showing && picker.asking?.browser?.entries?.isNotEmpty() == true }
        waitForIdle()
        return picker to { checkNotNull(answer) }
    }

    private companion object {
        val STEP = FileType("STEP files", listOf("step"))
        val LONG = FileType("STEP files with the dittoCAD document", listOf("stepx", "step", "stp"))
        val PROJECT = FileType("dittoCAD projects", listOf("dittocad"))
    }
}

private val keySource = object : Component() {}

/**
 * [code] pressed and let go with [modifiers], as the system hands keys over: each carries the system's own event, as the
 * window's do (UiCheck makes them the same way); [char] typed between, where it types one. A press the content leaves goes to the newest
 * of [popups], as the window hands it on, and one taken there types nothing, as the host's window has it.
 */
@OptIn(InternalComposeUiApi::class)
private fun ComposeScene.press(popups: OpenPopups, code: Int, modifiers: Int, char: Char = AwtKey.CHAR_UNDEFINED) {
    val now = System.currentTimeMillis()
    val ctrl = modifiers and InputEvent.CTRL_DOWN_MASK != 0
    val alt = modifiers and InputEvent.ALT_DOWN_MASK != 0
    fun send(id: Int, type: KeyEventType, keyCode: Int): Boolean {
        val awt = AwtKey(keySource, id, now, modifiers, keyCode, char)
        val typed = if (char == AwtKey.CHAR_UNDEFINED) 0 else char.code
        val event = KeyEvent(Key(keyCode), type, typed, isCtrlPressed = ctrl, isAltPressed = alt, nativeEvent = awt)
        if (sendKeyEvent(event)) return false
        return type == KeyEventType.KeyDown && keysOf(event)?.let(popups::keys) == true
    }
    val taken = send(AwtKey.KEY_PRESSED, KeyEventType.KeyDown, code)
    if (char != AwtKey.CHAR_UNDEFINED && !taken) send(AwtKey.KEY_TYPED, KeyEventType.Unknown, AwtKey.VK_UNDEFINED)
    send(AwtKey.KEY_RELEASED, KeyEventType.KeyUp, code)
}

/** [char] typed as the system hands it over. */
@OptIn(InternalComposeUiApi::class)
private fun ComposeScene.type(popups: OpenPopups, char: Char) = press(popups, AwtKey.getExtendedKeyCodeForChar(char.code), 0, char)
