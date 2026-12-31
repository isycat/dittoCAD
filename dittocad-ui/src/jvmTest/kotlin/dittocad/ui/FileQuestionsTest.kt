package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.FileWork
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The file dialog drawn as the window draws it: what it is asked shows, and what is chosen is answered. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class, kotlin.io.path.ExperimentalPathApi::class)
class FileQuestionsTest {
    private val root: Path = Files.createTempDirectory("file-dialog").toRealPath()
    private val parts = root.resolve("parts")

    init {
        parts.resolve("old").createDirectories()
        parts.resolve("lid.step").createFile()
        parts.resolve("notes.txt").createFile()
    }

    @AfterTest
    fun cleanUp() = root.deleteRecursively()

    @Test
    fun savingShowsFilesOfTheTypeAndAltSSavesTheNameWithItsEnding() = uiTest {
        val (dialog, answer) = shown(FileQuestion("Save as", FileWork.Save, listOf(STEP, MESH), "plate", parts))
        assertEquals(listOf("old", "lid.step"), dialog.state?.rows)
        onNodeWithText("lid.step").assertIsDisplayed()
        press { withKeyDown(Key.AltLeft) { pressKey(Key.S) } }
        settleUntil("the dialog answered") { answer().isCompleted }
        val chosen = assertNotNull(answer().await())
        assertEquals(parts.resolve("plate.step") to STEP, chosen.path to chosen.type)
        assertNull(chosen.git)
    }

    @Test
    fun savingOverAFileAsksInTheDialog() = uiTest {
        val (_, answer) = shown(FileQuestion("Save as", FileWork.Save, listOf(STEP), "lid", parts))
        press { withKeyDown(Key.AltLeft) { pressKey(Key.S) } }
        settleUntil("the question asked") { onAllNodesNamed("Replace") > 0 }
        assertEquals(false, answer().isCompleted)
        onNodeWithText("Replace").performClick()
        settleUntil("the dialog answered") { answer().isCompleted }
        assertEquals(parts.resolve("lid.step"), answer().await()?.path)
    }

    @Test
    fun escapeCancelsAndTheNextQuestionStartsWhereTheLastWasAnswered() = uiTest {
        val (dialog, answer) = shown(FileQuestion("Open", FileWork.Open, listOf(STEP), start = parts))
        // Nothing is typed as it opens: the list of files has the keyboard.
        onNode(isFocused()).performKeyInput { pressKey(Key.Escape) }
        settleUntil("the dialog answered") { answer().isCompleted }
        assertNull(answer().await())
        assertEquals(false, dialog.showing)
    }

    @Test
    fun aProjectIsSetUpForGitOnlyWithAnAddressThatFits() = uiTest {
        val (_, answer) = shown(FileQuestion("Save as project", FileWork.Save, listOf(PROJECT), "project.dittocad", parts))
        onNodeWithTag(FILE_DIALOG_GIT_URL).assertDoesNotExist()
        onNodeWithTag(FILE_DIALOG_GIT).performClick()
        waitForIdle()
        typedIn(hasTestTag(FILE_DIALOG_GIT_URL)).performTextReplacement("not a url")
        waitForIdle()
        onNodeWithText("Save").performClick()
        waitForIdle()
        assertEquals(false, answer().isCompleted, "an address that is none keeps the dialog open")
        typedIn(hasTestTag(FILE_DIALOG_GIT_URL)).performTextReplacement("https://github.com/isycat/cat-handle")
        waitForIdle()
        onNodeWithText("Save").performClick()
        settleUntil("the dialog answered") { answer().isCompleted }
        val chosen = assertNotNull(answer().await())
        assertEquals(parts.resolve("project.dittocad"), chosen.path)
        assertEquals(ProjectGitSetup("https://github.com/isycat/cat-handle.git"), chosen.git)
    }

    @Test
    fun savingAProjectWithoutGitLeavesGitNull() = uiTest {
        val (_, answer) = shown(FileQuestion("Save as project", FileWork.Save, listOf(PROJECT), "project.dittocad", parts))
        onNodeWithTag(FILE_DIALOG_GIT_URL).assertDoesNotExist()
        onNodeWithText("Save").performClick()
        settleUntil("the dialog answered") { answer().isCompleted }
        val chosen = assertNotNull(answer().await())
        assertEquals(parts.resolve("project.dittocad"), chosen.path)
        assertNull(chosen.git)
    }

    @Test
    fun savingAProjectWithNamedRootFileAndLocalGitSetup() = uiTest {
        val (_, answer) = shown(FileQuestion("Save as project", FileWork.Save, listOf(PROJECT), "project.dittocad", parts))
        onNode(isFocused() and hasSetTextAction()).performTextReplacement("Bracket.dittocad")
        waitForIdle()
        onNodeWithTag(FILE_DIALOG_GIT).performClick()
        waitForIdle()
        onNodeWithText("Save").performClick()
        settleUntil("the dialog answered") { answer().isCompleted }
        val chosen = assertNotNull(answer().await())
        assertEquals(parts.resolve("Bracket.dittocad"), chosen.path)
        assertEquals(ProjectGitSetup(remoteUrl = null), chosen.git)
    }

    @Test
    fun savingAProjectInAnExistingGitRepositoryDisablesGitSetup() = uiTest {
        val repo = root.resolve("repo").createDirectories()
        val init = ProcessBuilder("git", "init").directory(repo.toFile()).redirectErrorStream(true).start()
        assertEquals(0, init.waitFor(), "git init in test repo")
        val nested = repo.resolve("cad/bracket").createDirectories()
        nested.resolve("parts").createDirectories()
        val (_, answer) = shown(
            FileQuestion("Save as project", FileWork.Save, listOf(PROJECT), "project.dittocad", nested),
        )
        onNodeWithText(Language.spoken.pickerGitAlreadyInRepo()).assertIsDisplayed()
        onNodeWithTag(FILE_DIALOG_GIT).performClick()
        waitForIdle()
        onNodeWithTag(FILE_DIALOG_GIT_URL).assertDoesNotExist()
        onNodeWithText("Save").performClick()
        settleUntil("the dialog answered") { answer().isCompleted }
        val chosen = assertNotNull(answer().await())
        assertEquals(nested.resolve("project.dittocad"), chosen.path)
        assertNull(chosen.git, "git init stays off inside an existing repository")
    }

    @Test
    fun aProjectsDirectoryIsMadeWhereItIsNewAndTakenWhereItIsEmptyOrJustCloned() {
        parts.resolve("cloned/.git").createDirectories()
        parts.resolve("cloned/README.md").createFile()
        for (name in listOf("bracket", "old", "cloned")) {
            uiTest {
                val (_, answer) = shown(FileQuestion("Save as project", FileWork.Save, listOf(DIRECTORY, PROJECT), name, parts))
                onNodeWithTag(FILE_DIALOG_GIT).assertIsDisplayed()
                onNodeWithText("Save").performClick()
                settleUntil("$name answered") { answer().isCompleted }
                assertEquals(parts.resolve(name) to DIRECTORY, answer().await()?.let { it.path to it.type })
            }
        }
    }

    @Test
    fun aDirectoryThatHoldsSomethingOpensInsteadOfBeingSavedInto() = uiTest {
        val full = parts.resolve("full").createDirectories()
        full.resolve("lid.step").createFile()
        val (dialog, answer) = shown(FileQuestion("Save as project", FileWork.Save, listOf(DIRECTORY, PROJECT), "full", parts))
        onNodeWithText("Save").performClick()
        settleUntil("the directory opened") { dialog.state?.directory == full }
        assertEquals(false, answer().isCompleted, "nothing is saved over what it holds")
    }

    @Test
    fun saveAsGoesToAProjectOnceItsTypeIsChosen() = uiTest {
        val dialog = FileQuestions()
        var answer: Deferred<SaveChoice?>? = null
        setContent {
            val scope = rememberCoroutineScope()
            if (answer ==
                null
            ) {
                answer =
                    scope.async { DesktopFiles(dialog).choose("bracket", listOf(FileForm.PART, FileForm.STEP), onGitHub = false) }
            }
            DittoTheme { Box(Modifier.size(1000.dp, 700.dp)) { dialog.Shown() } }
        }
        settleUntil("the dialog showing its directory") { dialog.state?.directory != null }
        onNodeWithTag(FILE_DIALOG_GIT).assertDoesNotExist()
        onNodeWithText("${FileForm.PART.kind} (.dittocad)").performClick()
        waitForIdle()
        onNodeWithText(DIRECTORY.name).performClick()
        waitForIdle()
        onNodeWithTag(FILE_DIALOG_GIT).assertIsDisplayed()
        val directory = checkNotNull(dialog.state?.directory)
        onNodeWithText("Save").performClick()
        settleUntil("the dialog answered") { answer?.isCompleted == true }
        val place = directory.resolve("bracket").resolve(dittocad.model.document.ProjectFiles.ROOT)
        assertEquals(place.toString(), answer?.await()?.project?.place)
    }

    private fun ComposeUiTest.press(keys: androidx.compose.ui.test.KeyInjectionScope.() -> Unit) =
        onNode(isFocused() and hasSetTextAction()).performKeyInput(keys)

    private fun ComposeUiTest.onAllNodesNamed(name: String) = onAllNodes(androidx.compose.ui.test.hasText(name)).fetchSemanticsNodes().size

    /** The dialog asking [request], once its directory shows, and its answer. */
    private fun ComposeUiTest.shown(request: FileQuestion): Pair<FileQuestions, () -> Deferred<ChosenFile?>> {
        val dialog = FileQuestions()
        var answer: Deferred<ChosenFile?>? = null
        setContent {
            val scope = rememberCoroutineScope()
            if (answer == null) answer = scope.async { dialog.ask(request) }
            DittoTheme { Box(Modifier.size(1000.dp, 700.dp)) { dialog.Shown() } }
        }
        settleUntil("the dialog showing its directory") { dialog.state?.rows?.isNotEmpty() == true }
        waitForIdle()
        return dialog to { checkNotNull(answer) }
    }

    private companion object {
        val STEP = FileType("STEP files", listOf("step", "stp"))
        val MESH = FileType("STL files", listOf("stl"))
        val PROJECT = DesktopFiles.PROJECT
        val DIRECTORY = DesktopFiles.PROJECT_DIRECTORY
    }
}
