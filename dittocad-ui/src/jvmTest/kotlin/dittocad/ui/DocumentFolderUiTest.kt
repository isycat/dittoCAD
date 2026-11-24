package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ProjectFolder
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A document saved as a folder for version control and opened from it, as the window does (owner report 515). */
class DocumentFolderUiTest {
    /** Files in memory by place, folders by the places of the files in them; the folder dialog hands back [folder]. */
    private class FolderFiles : PlacedFiles {
        val stored = sortedMapOf<String, String>()
        var folder: String? = null

        override suspend fun pick(): OpenedFile? = null

        override suspend fun read(place: String): OpenedFile =
            stored[place]?.let { OpenedFile(place.substringAfterLast('/').substringBeforeLast('.'), it, place, FileForm.of(place)) }
                ?: throw FileFailure("$place is not there any more")

        override suspend fun choose(name: String, forms: List<FileForm>): String? = null

        override suspend fun chooseFolder(title: String): String? = folder

        override fun placeIn(folder: String, name: String, form: FileForm): String = "$folder/$name.${form.extension}"

        override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile? = null

        private fun folderOf(place: String) = place.substringBeforeLast('/') + "/"

        override suspend fun readFolder(place: String): Map<String, String> = folderOf(place).let { folder ->
            stored.filterKeys { it.startsWith(folder) }.mapKeys { it.key.removePrefix(folder) }
        }

        override suspend fun writeFolder(place: String, files: Map<String, String>) {
            val folder = folderOf(place)
            val existing = stored.keys.filter { it.startsWith(folder) }.map { it.removePrefix(folder) }.toSet()
            ProjectFolder.stale(existing, files.keys).forEach { stored.remove(folder + it) }
            files.forEach { (at, text) -> stored[folder + at] = text }
        }
    }

    private val files = FolderFiles()
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample, RunPreferences(), files)
    private val partFiles = checkNotNull(workspace.files)

    @Test
    fun saveAsFolderWritesTheDocumentsFilesAndSaveWritesThemBackWithoutAsking() = runBlocking {
        files.folder = "work/bracket"
        files.stored["work/bracket/README.md"] = "kept beside it"
        assertTrue(workspace.runCommand(FolderCommands.SAVE_AS_FOLDER))
        partFiles.perform(FileRequest.Save(sample, ask = true, form = FileForm.FOLDER))
        val root = "work/bracket/${ProjectFolder.ROOT}"
        assertEquals(root, sample.place)
        assertEquals("bracket", sample.title, "a document saved as a folder takes the folder's name")
        assertFalse(sample.dirty)
        assertEquals(DocumentFormat.encode(Document.of(sample.part)), DocumentFormat.encode(ProjectFolder.read(files.readFolder(root))))
        sample.setParameter("hole", "6 mm")
        files.folder = null
        assertTrue(workspace.runCommand(Commands.SAVE))
        partFiles.perform(FileRequest.Save(sample, ask = false))
        assertFalse(sample.dirty, "saved where it came from, without asking")
        val hole = ProjectFolder.read(files.readFolder(root)).parts.single().parameters.first { it.name == "hole" }
        assertEquals("6 mm", hole.expression)
        assertEquals("kept beside it", files.stored["work/bracket/README.md"], "a file the folder does not make is left alone")
        assertEquals(listOf(root), partFiles.recent)
    }

    @Test
    fun aPartRenamedAndSavedLeavesNoFilesUnderItsOldName() = runBlocking {
        files.folder = "bracket"
        partFiles.perform(FileRequest.Save(sample, ask = true, form = FileForm.FOLDER))
        val old = sample.document.parts.single().let { "bracket/${it.name} ${it.id.value}/" }
        assertTrue(files.stored.keys.any { it.startsWith(old) })
        sample.changeDocument(sample.document.updatingPart(sample.document.parts.single().id) { it.copy(name = "Lid") })
        partFiles.perform(FileRequest.Save(sample, ask = false))
        val after = files.stored.keys
        assertTrue(after.none { it.startsWith(old) }, "the part's files moved to its new name")
        assertTrue(after.any { it.startsWith("bracket/Lid ") && it.endsWith(ProjectFolder.PART) })
    }

    @Test
    fun aFolderOpensByItsOwnFileAsTheDocumentItHolds() = runBlocking {
        ProjectFolder.write(Document.of(SampleModel.document())).forEach { (at, text) -> files.stored["lid/$at"] = text }
        partFiles.perform(FileRequest.OpenAt("lid/${ProjectFolder.ROOT}"))
        assertEquals("lid", workspace.front?.title)
        assertEquals(SampleModel.document(), workspace.front?.part)
        assertEquals("lid/${ProjectFolder.ROOT}", workspace.front?.place)
    }

    @Test
    fun theDesktopWritesAFolderWholeAndTakesAwayOnlyItsOwnFilesNoLongerWritten() = runBlocking {
        val folder = Files.createTempDirectory("dittocad-folder").toFile()
        try {
            val desktop = DesktopFiles { null }
            val root = folder.resolve(ProjectFolder.ROOT).path
            folder.resolve(".git").mkdirs()
            folder.resolve(".git/config").writeText("[core]")
            folder.resolve("notes.txt").writeText("mine")
            val first = Document.of(SampleModel.document())
            desktop.writeFolder(root, ProjectFolder.write(first))
            assertEquals(DocumentFormat.encode(first), DocumentFormat.encode(ProjectFolder.read(desktop.readFolder(root))))
            val renamed = first.updatingPart(first.parts.single().id) { it.copy(name = "Lid") }
            desktop.writeFolder(root, ProjectFolder.write(renamed))
            assertEquals(DocumentFormat.encode(renamed), DocumentFormat.encode(ProjectFolder.read(desktop.readFolder(root))))
            assertEquals(
                setOf(".git", "Lid ${first.parts.single().id.value}", "notes.txt", ProjectFolder.ROOT),
                folder.list()?.toSet(),
                "the old part's folder is gone",
            )
            assertEquals("[core]", folder.resolve(".git/config").readText())
        } finally {
            folder.deleteRecursively()
        }
    }
}
