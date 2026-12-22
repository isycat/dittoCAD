package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Part
import dittocad.model.document.ProjectFiles
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.concurrent.thread
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A project's save leaves its files all as they were or all as saved, wherever it fails or is cut off: tried at every
 * change it makes on the disk, one after another.
 */
class ProjectSaveTest {
    private val home: Path = Files.createTempDirectory("project-save")

    /** The program killed: nothing it would do after runs. */
    private class Killed : Error()

    private fun killedAt(cut: Int, made: Int) {
        if (made == cut) throw Killed()
    }

    @AfterTest
    fun removeFiles() {
        home.toFile().deleteRecursively()
    }

    private val old = mapOf(ProjectFiles.ROOT to "old root", "lid_1/part.dittocad" to "old lid", "pin_2/part.dittocad" to "old pin")

    // One file changed, one in a new directory, one gone with its directory.
    private val new =
        mapOf("seat_3/deep_4/part.dittocad" to "new seat", ProjectFiles.ROOT to "new root", "lid_1/part.dittocad" to "new lid")
    private val gone = setOf("pin_2/part.dittocad")

    private fun projectAsItWas(name: String): Path {
        val folder = Files.createDirectory(home.resolve(name))
        old.forEach { (at, text) -> folder.resolve(at).also { Files.createDirectories(it.parent) }.writeText(text) }
        folder.resolve("notes.txt").writeText("mine")
        Files.createDirectory(folder.resolve("empty"))
        return folder.resolve(ProjectFiles.ROOT)
    }

    /** Every file under the project and what it holds; an empty directory as itself. */
    private fun held(root: Path): Map<String, String> = root.parent.toFile().walkTopDown()
        .filter { it.isFile || it.list()?.isEmpty() == true }
        .associate { it.relativeTo(root.parent.toFile()).invariantSeparatorsPath to if (it.isFile) it.readText() else "" }

    private val beside = mapOf("notes.txt" to "mine", "empty" to "")

    /** How many changes the save makes on the disk where nothing stops it. */
    private fun changes(): Int {
        var made = 0
        val root = projectAsItWas("counted")
        ProjectSave(root) { made++ }.write(new, gone)
        assertEquals(new + beside, held(root), "what stands beside the project is left alone")
        return made
    }

    @Test
    fun aSaveThatFailsAtAnyChangeLeavesEveryFileAsItWas() {
        val outcomes = (1..changes()).map { failing ->
            val root = projectAsItWas("fails-$failing")
            var made = 0
            val save = ProjectSave(root) { if (++made == failing) throw IOException("the disk is full") }
            val saved = runCatching { save.write(new, gone) }.isSuccess
            // Leftovers that could not be cleared go the next time.
            if (saved) ProjectSave(root).settle()
            assertEquals((if (saved) new else old) + beside, held(root), "failed at change $failing")
            saved
        }
        assertTrue(outcomes.count { !it } > new.size + gone.size, "each file's own change failed in its turn")
        assertEquals(outcomes.sorted(), outcomes, "once every file is in place, the save is done")
    }

    @Test
    fun aSaveCutOffAtAnyChangeIsMadeWholeTheNextTimeTheProjectIsRead() {
        val finished = (1..changes()).map { cut ->
            val root = projectAsItWas("cut-$cut")
            var made = 0
            assertFailsWith<Killed> { ProjectSave(root) { if (++made == cut) throw Killed() }.write(new, gone) }
            ProjectSave(root).settle()
            val now = held(root)
            assertTrue(now == new + beside || now == old + beside, "cut off at change $cut: $now")
            now == new + beside
        }
        assertEquals(finished.sorted(), finished, "undone until all is on the disk, finished from then on")
        assertTrue(true in finished && false in finished)
    }

    @Test
    fun oneCutOffWhileItIsPutBackOrSettledIsMadeWholeAllTheSame() {
        val all = changes()
        for (failing in 1..all) {
            for (cut in 1..all) {
                val root = projectAsItWas("twice-$failing-$cut")
                var made = 0
                val stopping = ProjectSave(root) {
                    killedAt(failing + cut, ++made)
                    if (made == failing) throw IOException("the disk is full")
                }
                runCatching { stopping.write(new, gone) }
                var settling = 0
                runCatching { ProjectSave(root) { killedAt(cut, ++settling) }.settle() }
                ProjectSave(root).settle()
                val now = held(root)
                assertTrue(now == new + beside || now == old + beside, "failed at $failing, cut off $cut later: $now")
                root.parent.toFile().deleteRecursively()
            }
        }
    }

    @Test
    fun aStaleFileGoesOnlyOnceEveryNewOneIsInPlace() {
        val root = projectAsItWas("order")
        ProjectSave(root) { changed ->
            if (changed ==
                root.resolveSibling("pin_2/part.dittocad")
            ) {
                new.forEach { (at, text) -> assertEquals(text, root.resolveSibling(at).readText()) }
            }
        }.write(new, gone)
        assertFalse(root.resolveSibling("pin_2").exists())
    }

    @Test
    fun whatCannotBePutBackIsNamed() {
        val root = projectAsItWas("stuck")
        val lid = root.resolveSibling("lid_1/part.dittocad")
        var failing = false
        val failed = assertFailsWith<IOException> {
            ProjectSave(root) { changed ->
                if (changed == root.resolveSibling("pin_2/part.dittocad")) failing = true
                if (failing && (changed == lid || changed.endsWith("pin_2/part.dittocad"))) throw IOException("it is in use")
            }.write(new, gone)
        }
        assertTrue("it is in use" in failed.message.orEmpty() && "lid_1/part.dittocad" in failed.message.orEmpty(), failed.message)
        assertFalse("seat_3" in failed.message.orEmpty(), "what was put back is not named: ${failed.message}")
        ProjectSave(root).settle()
        assertEquals(old + beside, held(root), "put back once it can be")
    }

    @Test
    fun aNoteThatNamesAFileOutsideTheProjectReachesNothing() {
        val outside = home.resolve("mine.dittocad").also { it.writeText("mine") }
        val root = projectAsItWas("from-anyone")
        root.resolveSibling(
            "${ProjectFiles.ROOT}.replacing.writing",
        ).writeText("files: []\nadded: []\ngone: [\"../mine.dittocad\"]\nwhole: true\n")
        assertFailsWith<IOException> { ProjectSave(root).settle() }
        assertEquals("mine", outside.readText())
    }

    @Test
    fun openingAProjectWhoseSaveWasCutOffFindsItWhole() = runBlocking {
        val first = Document.of(Part(name = "Lid"))
        val saved = first.addingPart("Pin").first
        val desktop = DesktopFiles()
        val root = Files.createDirectory(home.resolve("opened")).resolve(ProjectFiles.ROOT)
        desktop.writeProject(root.toString(), ProjectFiles.write(first))
        assertFailsWith<Killed> {
            // Killed with the project's own file replaced and its new part's not yet.
            ProjectSave(root) { if (it.endsWith(ProjectFiles.PART) && it.parent.fileName.toString().startsWith("pin")) throw Killed() }
                .write(ProjectFiles.write(saved), emptySet())
        }
        assertEquals(
            DocumentFormat.encode(saved),
            DocumentFormat.encode(ProjectFiles.read(desktop.readProject(root.toString()))),
        )
        assertTrue(held(root).keys.none { it.endsWith(WRITING) })
    }

    @Test
    fun aProjectIsReadOnlyOnceAnotherWindowHasEndedItsSave() = runBlocking {
        val lock = home.resolve("turns/project-saves.lock")
        val root = projectAsItWas("shared")
        val order = java.util.Collections.synchronizedList(ArrayList<String>())
        val begun = java.util.concurrent.CountDownLatch(1)
        val saving = thread {
            ProjectTurn(lock).taken {
                begun.countDown()
                ProjectSave(root).write(new, gone)
                order += "saved"
            }
        }
        begun.await()
        ProjectTurn(lock).taken { order += "read ${root.readText()}" }
        saving.join()
        assertEquals(listOf("saved", "read new root"), order)
        FileChannel.open(lock, StandardOpenOption.WRITE).use { assertTrue(checkNotNull(it.tryLock()).isValid, "let go of after") }
    }

    @Test
    fun aFileThatCannotBeWrittenIsLeftAsItWasWithNothingBesideIt() = runBlocking {
        val folder = Files.createDirectory(home.resolve("single"))
        // A directory stands where the file goes, so the last step of the write fails.
        val file = Files.createDirectory(folder.resolve("lid.dittocad")).also { it.resolve("kept").writeText("kept") }
        assertFailsWith<FileFailure> { DesktopFiles().write("new".encodeToByteArray(), "lid", file.toString()) }
        assertEquals(listOf("lid.dittocad"), folder.toFile().list()?.toList())
        assertEquals("kept", file.resolve("kept").readText())
    }
}
