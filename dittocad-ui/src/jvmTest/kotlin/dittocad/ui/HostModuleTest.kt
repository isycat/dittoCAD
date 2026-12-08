package dittocad.ui

import com.isycat.editormodule.Command
import com.isycat.editormodule.Log
import com.isycat.editormodule.host.DesktopHost
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import com.isycat.editormodule.host.perform
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Part
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import toolkit.files.FilePath
import toolkit.files.filePath
import toolkit.files.systemFiles
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** dittoCAD's documents as the editor module host opens, saves, saves as and recovers them, through dittoCAD's module. */
class HostModuleTest {
    private val folder: Path = Files.createTempDirectory("host-module")
    private val workspace = Workspace(documentFiles = DesktopFiles())
    private val documents = HostDocuments(
        "dittoCAD",
        HostExtensions.of(listOf(DittoCadModule(workspace))),
        Log(),
        NoDialogs,
        CoroutineScope(Dispatchers.Unconfined),
        platform = DesktopHost(Dispatchers.Unconfined),
    )

    @AfterTest
    fun removeFiles() {
        folder.toFile().deleteRecursively()
    }

    private fun fileOf(name: String, vararg parts: String): Path {
        val document = parts.drop(1).fold(Document.of(Part(name = parts.first()))) { made, part -> made.addingPart(part).first }
        return folder.resolve("$name.dittocad").also { it.writeText(DocumentFormat.encode(document)) }
    }

    private fun partsIn(file: Path): List<String> = DocumentFormat.decode(file.readText()).parts.map { it.name }

    @Test
    fun theHostOpensADittocadFileAsADocumentOfItsParts() {
        assertEquals(listOf("dittocad"), documents.extensions.files.flatMap { it.extensions }, "the module's file type is the host's")
        documents.open(fileOf("bracket", "Bracket").filePath)
        val opened = assertIs<HostedDocument>(documents.front, "opened: ${documents.problem}")
        assertEquals("bracket", opened.title)
        assertEquals(listOf("Bracket"), opened.session.document.parts.map { it.name })
        assertFalse(opened.dirty)
        assertFalse(opened.untitled)
    }

    @Test
    fun anEditIsUnsavedUntilTheHostSavesItToItsFile() {
        val file = fileOf("bracket", "Bracket")
        documents.open(file.filePath)
        val opened = assertIs<HostedDocument>(documents.front)
        opened.session.changeDocument(opened.session.document.addingPart("Plate").first)
        assertTrue(documents.unsaved(opened), "an edit is unsaved")
        documents.save(opened)
        assertFalse(documents.unsaved(opened), "saved: ${documents.problem}")
        assertEquals(listOf("Bracket", "Plate"), partsIn(file))
        assertTrue(opened.session.canUndo, "saving leaves the history as it was")
    }

    @Test
    fun theHostsUndoRedoAndHistoryAreTheSessionsOwn() {
        val file = fileOf("bracket", "Bracket")
        documents.open(file.filePath)
        val opened = assertIs<HostedDocument>(documents.front)
        opened.session.changeDocument(opened.session.document.addingPart("Plate").first)
        opened.session.changeDocument(opened.session.document.addingPart("Lid").first)
        assertEquals(2, opened.undo.history.size)
        assertEquals(opened.session.undoSteps.first(), opened.undo.history.last().name, "the newest step is worded as the session words it")
        assertEquals(0, opened.undo.savedAt, "saved as opened")
        perform(documents, Command.UNDO)
        assertEquals(listOf("Bracket", "Plate"), opened.session.document.parts.map { it.name })
        assertEquals(1, opened.undo.future.size)
        perform(documents, Command.REDO)
        assertEquals(listOf("Bracket", "Plate", "Lid"), opened.session.document.parts.map { it.name })
        opened.undo.jumpTo(0)
        assertEquals(listOf("Bracket"), opened.session.document.parts.map { it.name }, "a jump in the History panel")
        assertFalse(opened.dirty)
        opened.undo.jumpTo(2)
        documents.save(opened)
        assertEquals(2, opened.undo.savedAt, "saved after both steps")
    }

    @Test
    fun saveAsWritesTheDocumentAsItWasTakenAndTheTabFollowsTheNewFile() = runBlocking {
        documents.open(fileOf("bracket", "Bracket").filePath)
        val opened = assertIs<HostedDocument>(documents.front)
        opened.session.changeDocument(opened.session.document.addingPart("Plate").first)
        val taken = checkNotNull(opened.snapshot())
        // An edit made while the copy is written is no part of it, and stays unsaved.
        opened.session.changeDocument(opened.session.document.addingPart("Lid").first)
        val other = folder.resolve("copy.dittocad")
        taken.write(systemFiles, other.filePath)
        taken.savedAs(other.filePath)
        assertEquals(listOf("Bracket", "Plate"), partsIn(other))
        assertEquals("copy", opened.title)
        assertEquals(other.filePath, opened.file)
        assertTrue(opened.dirty, "the part added while it was written is not saved")
    }

    @Test
    fun aCrashCopyReopensAsUnsavedWorkOnTheFileItWasOf() = runBlocking {
        val file = fileOf("bracket", "Bracket")
        val copy = fileOf("kept", "Bracket", "Plate")
        val type = documents.extensions.files.single()
        val recovered = assertIs<HostedDocument>(type.recover(documents.documentContext, copy.filePath, file.filePath))
        assertEquals(listOf("Bracket", "Plate"), recovered.session.document.parts.map { it.name })
        assertTrue(recovered.dirty, "the kept work is not saved")
        assertEquals(file.filePath, recovered.file)
        recovered.session.undo()
        assertEquals(listOf("Bracket"), recovered.session.document.parts.map { it.name }, "one undo goes back to the file as saved")
    }

    @Test
    fun aCrashCopyOfADocumentNeverSavedReopensUntitled() = runBlocking {
        val copy = fileOf("kept", "Bracket")
        val type = documents.extensions.files.single()
        val recovered = assertIs<HostedDocument>(type.recover(documents.documentContext, copy.filePath, null))
        assertTrue(recovered.untitled)
        assertTrue(recovered.dirty)
        assertEquals(listOf("Bracket"), recovered.session.document.parts.map { it.name })
    }

    private object NoDialogs : HostDialogs {
        override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? = null

        override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = null
    }
}
