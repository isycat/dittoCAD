package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.deleteRecursively
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The file picker drawn as the window draws it: its rows, places and foot show, and keys reach it as they are pressed. */
@OptIn(ExperimentalTestApi::class, kotlin.io.path.ExperimentalPathApi::class)
class FilePickerViewTest {
    private val root: Path = Files.createTempDirectory("picker-view").toRealPath()

    init {
        root.resolve("parts/old").createDirectories()
        root.resolve("parts/lid.step").createFile()
    }

    @AfterTest
    fun cleanUp() = root.deleteRecursively()

    @Test
    fun savingShowsTheFolderAndAltSSavesWhatIsNamed() = uiTest {
        val places = listOf(PlaceGroup("Places", listOf(FilePlace("Home", root, PlaceKind.HOME))))
        val picker = FilePicker({ places }, HostOs.WINDOWS)
        val keys = PickerAction.entries.associate { it.id to it.keysOn(HostOs.WINDOWS) }
        var answer: Deferred<Path?>? = null
        setContent {
            val scope = rememberCoroutineScope()
            if (answer ==
                null
            ) {
                answer =
                    scope.async {
                        picker.ask(
                            PickerRequest(
                                "Save as",
                                PickerMode.SAVE,
                                listOf(FileType("STEP files", listOf("step"))),
                                "plate",
                                root.resolve("parts"),
                            ),
                        )
                    }
            }
            DittoTheme {
                CompositionLocalProvider(LocalKeys provides keys::get) {
                    Box(Modifier.size(1000.dp, 700.dp)) { FilePickerView(picker) }
                }
            }
        }
        waitUntil(timeoutMillis = 10_000) { picker.showing && picker.asking?.browser?.entries?.isNotEmpty() == true }
        waitForIdle()
        onNodeWithTag(FILE_PICKER).assertIsDisplayed()
        onNodeWithTag(FILE_PICKER_ROW + "lid.step").assertIsDisplayed()
        onNodeWithTag(FILE_PICKER_PLACE + "Home").assertIsDisplayed()
        onNodeWithTag(FILE_PICKER_NAME).assertIsDisplayed()
        onRoot().performKeyInput {
            keyDown(Key.AltLeft)
            pressKey(Key.S)
            keyUp(Key.AltLeft)
        }
        waitUntil(timeoutMillis = 10_000) { answer?.isCompleted == true }
        assertEquals(root.resolve("parts/plate.step"), answer?.await())
    }
}
