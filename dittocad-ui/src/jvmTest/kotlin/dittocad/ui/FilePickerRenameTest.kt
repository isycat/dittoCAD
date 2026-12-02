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
import kotlin.io.path.exists
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A rename in the file picker is left as any field is (docs/ux-standards.md §16, A rename is one field in place): Enter,
 * a press on another row, or going to another folder takes what is typed; Escape puts the name back; a name refused
 * says why and stays to type.
 */
@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class FilePickerRenameTest {
    private val root: Path = Files.createTempDirectory("picker-rename").toRealPath()

    init {
        root.resolve("parts/old").createDirectories()
        root.resolve("parts/bracket.step").createFile()
        root.resolve("parts/lid.step").createFile()
    }

    @AfterTest
    fun cleanUp() = root.deleteRecursively()

    private fun asking(test: suspend FilePicker.(FilePicker.Asking) -> Unit) = runBlocking {
        val picker = FilePicker({ emptyList() }, HostOs.WINDOWS, Dispatchers.Unconfined)
        val answer: Deferred<Path?> = async { picker.ask(PickerRequest("t", PickerMode.OPEN, start = root.resolve("parts"))) }
        while (!picker.showing) yield()
        val now = checkNotNull(picker.asking)
        now.browser.load()
        picker.test(now)
        repeat(3) { yield() }
        if (picker.showing) picker.cancel()
        answer.await()
    }

    private fun FilePicker.Asking.renaming(name: String, to: String) {
        browser.click(browser.shown.indexOfFirst { it.name == name })
        picker.act(PickerAction.RENAME)
        assertEquals(root.resolve("parts/$name"), browser.edits.renaming)
        browser.edits.renameText = to
    }

    @Test
    fun leavingTheRenameTakesWhatIsTyped() {
        asking { now ->
            now.renaming("lid.step", "cover.step")
            now.browser.edits.leave()
            repeat(3) { yield() }
            assertNull(now.browser.edits.renaming)
            assertTrue(root.resolve("parts/cover.step").exists(), "the name typed is taken")
            assertFalse(root.resolve("parts/lid.step").exists())
        }
    }

    @Test
    fun goingToAnotherFolderTakesWhatIsTypedAndStaysThere() {
        asking { now ->
            now.renaming("lid.step", "cover.step")
            now.browser.history.go(root.resolve("parts/old"))
            repeat(3) { yield() }
            assertTrue(root.resolve("parts/cover.step").exists())
            assertEquals(root.resolve("parts/old"), now.browser.folder, "the rename does not go back to its folder")
        }
    }

    @Test
    fun escapePutsTheNameBack() {
        asking { now ->
            now.renaming("lid.step", "cover.step")
            back()
            now.browser.edits.leave()
            repeat(3) { yield() }
            assertTrue(root.resolve("parts/lid.step").exists())
            assertFalse(root.resolve("parts/cover.step").exists())
        }
    }

    @Test
    fun aNameRefusedOnLeavingSaysWhyAndIsRenamedAgain() {
        asking { now ->
            now.renaming("lid.step", "bad:name.step")
            now.browser.edits.leave()
            repeat(3) { yield() }
            assertEquals(root.resolve("parts/lid.step"), now.browser.edits.renaming)
            assertEquals("bad:name.step", now.browser.edits.renameText)
            assertTrue(now.browser.problem.orEmpty().isNotEmpty())
        }
    }
}
