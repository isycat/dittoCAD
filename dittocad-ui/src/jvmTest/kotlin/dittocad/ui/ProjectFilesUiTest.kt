package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ProjectFiles
import dittocad.model.document.ProjectPieces
import dittocad.model.evaluation.addingAssembly
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A document saved as a project for version control and opened from it, as the window does (regression case 515,
 * decision 16; FEAT-21 to FEAT-24): `project.dittocad` or `<name>.dittocad` at the top, every file YAML.
 */
class ProjectFilesUiTest {
    /** Files in memory by place; the save picker hands back [root]. */
    private class MemoryFiles : PlacedFiles {
        val stored = sortedMapOf<String, String>()
        var root: String? = null
        var gitChoice: ProjectGitSetup? = null
        var gitSetUp: Pair<String, ProjectGitSetup>? = null
        var whileWriting: () -> Unit = {}

        override suspend fun pick(): OpenedFile? = null

        override suspend fun read(place: String): OpenedFile =
            stored[place]?.let { OpenedFile(place.substringAfterLast('/').substringBeforeLast('.'), it, place, FileForm.of(place)) }
                ?: throw FileFailure("$place is not there any more")

        override suspend fun choose(name: String, forms: List<FileForm>, onGitHub: Boolean): SaveChoice? = null

        override suspend fun chooseFolder(title: String): String? = null

        override suspend fun chooseProject(title: String, name: String): ProjectChoice? = root?.let { ProjectChoice(it, gitChoice) }

        override fun placeIn(folder: String, name: String, form: FileForm): String = "$folder/$name.${form.extension}"

        override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile? = null

        private fun folderOf(place: String) = place.substringBeforeLast('/') + "/"

        override suspend fun readProject(place: String): Map<String, String> = folderOf(place).let { folder ->
            val inside = stored.filterKeys { it.startsWith(folder) }.mapKeys { it.key.removePrefix(folder) }
            inside.filterKeys { it in ProjectFiles.own(inside.keys, place.substringAfterLast('/')) }
        }

        override suspend fun writeProject(place: String, files: Map<String, String>, gone: Set<String>?, git: ProjectGitSetup?) {
            whileWriting()
            val folder = folderOf(place)
            val existing = stored.keys.filter { it.startsWith(folder) }.map { it.removePrefix(folder) }.toSet()
            (gone ?: ProjectFiles.stale(existing, files.keys)).forEach { stored.remove(folder + it) }
            files.forEach { (at, text) -> stored[folder + at] = text }
            if (git != null) gitSetUp = place to git
        }

        /** The places of the files read by themselves, as a piece reads them. */
        val read = mutableListOf<String>()

        override suspend fun openPiece(place: String, piece: String): ProjectPieces.Opened {
            val folder = folderOf(place)
            val source = object : ProjectPieces.Source {
                override fun read(place: String): String = stored.getValue(folder + place).also { read += folder + place }

                override fun list(folder: String): List<String> = stored.keys.filter { it.startsWith(folderOf(place) + folder) }
                    .map { it.removePrefix(folderOf(place) + folder) }
                    .map { rest -> if ('/' in rest) rest.substringBefore('/') + "/" else rest }.distinct()
            }
            return ProjectPieces.open(source, place.substringAfterLast('/'), piece.removePrefix(folder))
        }

        override suspend fun projectOf(place: String): String? {
            var folder = place.substringBeforeLast('/', "")
            while (folder.isNotEmpty()) {
                val top = stored.keys.filter { it.substringBeforeLast('/') == folder }.map { it.substringAfterLast('/') }
                val found = ProjectFiles.rootOf(top) { ProjectFiles.saysProject(stored.getValue("$folder/$it")) }
                if (found is ProjectFiles.Root.At) return "$folder/${found.name}"
                folder = folder.substringBeforeLast('/', "")
            }
            return null
        }
    }

    private val files = MemoryFiles()
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample, RunPreferences(), files)
    private val partFiles = checkNotNull(workspace.files)

    @Test
    fun saveAsProjectWritesTheProjectAndSaveWritesItBackWithoutAsking() = runBlocking {
        files.root = "work/bracket/${ProjectFiles.ROOT}"
        files.stored["work/bracket/README.md"] = "kept beside it"
        assertTrue(workspace.runCommand(ProjectCommands.SAVE_AS_PROJECT))
        partFiles.perform(FileRequest.Save(sample, ask = true, asProject = true))
        val root = "work/bracket/${ProjectFiles.ROOT}"
        assertEquals(root, sample.place)
        assertEquals("bracket", sample.title, "a project whose own file is project.dittocad takes its directory's name")
        assertFalse(sample.dirty)
        assertTrue(files.stored.keys.filter { it != "work/bracket/README.md" }.all { it.endsWith(".dittocad") }, "every file is .dittocad")
        assertTrue(files.stored.values.none { it.trimStart().startsWith("{") }, "no file is JSON")
        assertEquals(DocumentFormat.encode(Document.of(sample.part)), DocumentFormat.encode(ProjectFiles.read(files.readProject(root))))
        sample.setParameter("hole", "6 mm")
        files.root = null
        assertTrue(workspace.runCommand(Commands.SAVE))
        partFiles.perform(FileRequest.Save(sample, ask = false))
        assertFalse(sample.dirty, "saved where it came from, without asking")
        val hole = ProjectFiles.read(files.readProject(root)).parts.single().parameters.first { it.name == "hole" }
        assertEquals("6 mm", hole.expression)
        assertEquals("kept beside it", files.stored["work/bracket/README.md"], "a file the project does not make is left alone")
        assertEquals(listOf(root), partFiles.recent)
    }

    @Test
    fun editsDuringAProjectSaveStayOpenAndUnsaved() = runBlocking {
        files.root = "work/bracket/${ProjectFiles.ROOT}"
        val before = sample.document
        files.whileWriting = { sample.setParameter("hole", "6 mm") }
        partFiles.perform(FileRequest.Save(sample, ask = true, thenClose = true, asProject = true))
        assertEquals(before, sample.savedDocument)
        assertTrue(sample.dirty)
        assertEquals(sample, workspace.front)

        files.whileWriting = {
            sample.view.select(Selection.Feature(sample.part.features.first().id))
            sample.setGroup(1)
        }
        partFiles.perform(FileRequest.Save(sample, ask = false, thenClose = true))
        assertEquals(sample.document, sample.savedDocument)
        assertTrue(sample.dirty, "the selection group was added after the write started")
        assertEquals(sample, workspace.front)
    }

    @Test
    fun saveAsProjectRunsGitSetupWhenRequested() = runBlocking {
        val root = "work/bracket/${ProjectFiles.ROOT}"
        val setup = ProjectGitSetup("https://github.com/isycat/bracket.git")
        files.root = root
        files.gitChoice = setup
        partFiles.perform(FileRequest.Save(sample, ask = true, asProject = true))
        assertEquals(root to setup, files.gitSetUp)
    }

    @Test
    fun aProjectMayBeNamedForItself() = runBlocking {
        files.root = "work/Bracket.dittocad"
        partFiles.perform(FileRequest.Save(sample, ask = true, asProject = true))
        assertEquals("Bracket", sample.title)
        assertTrue(ProjectFiles.saysProject(files.stored.getValue("work/Bracket.dittocad")))
        assertEquals(
            DocumentFormat.encode(Document.of(sample.part)),
            DocumentFormat.encode(ProjectFiles.read(files.readProject("work/Bracket.dittocad"), "Bracket.dittocad")),
        )
    }

    @Test
    fun aPartRenamedAndSavedLeavesNoFilesUnderItsOldName() = runBlocking {
        files.root = "bracket/${ProjectFiles.ROOT}"
        partFiles.perform(FileRequest.Save(sample, ask = true, asProject = true))
        val old = sample.document.parts.single().let { "bracket/${ProjectFiles.nameOf(it.name, it.id.value)}/" }
        assertTrue(files.stored.keys.any { it.startsWith(old) })
        sample.changeDocument(sample.document.updatingPart(sample.document.parts.single().id) { it.copy(name = "Lid") })
        partFiles.perform(FileRequest.Save(sample, ask = false))
        val after = files.stored.keys
        assertTrue(after.none { it.startsWith(old) }, "the part's files moved to its new name")
        assertTrue(after.any { it.startsWith("bracket/lid_") && it.endsWith(ProjectFiles.PART) })
    }

    @Test
    fun aProjectOpensByItsOwnFileAsTheDocumentItHolds() = runBlocking {
        ProjectFiles.write(Document.of(SampleModel.document())).forEach { (at, text) -> files.stored["lid/$at"] = text }
        partFiles.perform(FileRequest.OpenAt("lid/${ProjectFiles.ROOT}"))
        assertEquals("lid", workspace.front?.title)
        assertEquals(SampleModel.document(), workspace.front?.part)
        assertEquals("lid/${ProjectFiles.ROOT}", workspace.front?.place)
    }

    /** A project of the sample part at the top and an assembly Hinge holding a Pin and a Leaf. */
    private fun hinged(): Document {
        val (withHinge, hinge) = Document.of(SampleModel.document()).addingAssembly("Hinge")
        val (withPin, _) = withHinge.addingPart("Pin", hinge)
        return withPin.addingPart("Leaf", hinge).first
    }

    @Test
    fun anAssemblyOfAProjectOpensByItselfAndSavesOnlyItsOwnFiles() = runBlocking {
        val whole = hinged()
        ProjectFiles.write(whole).forEach { (at, text) -> files.stored["lid/$at"] = text }
        val outside = files.stored.filterKeys { !it.startsWith("lid/hinge_") && it != "lid/${ProjectFiles.ROOT}" }
        val piece = files.stored.keys.single { it.startsWith("lid/hinge_") && it.endsWith(ProjectFiles.ASSEMBLY) }
        partFiles.perform(FileRequest.OpenAt(piece))
        val session = checkNotNull(workspace.front)
        assertEquals(piece, session.place, "saved back as the piece it was opened as")
        assertEquals("Hinge", session.title)
        assertEquals(listOf("Pin", "Leaf"), session.document.parts.map { it.name })
        assertTrue(files.read.none { it in outside }, "nothing outside the assembly is read: ${files.read}")
        val pin = session.document.parts.first().id
        session.changeDocument(session.document.updatingPart(pin) { it.copy(name = "Axle") })
        partFiles.perform(FileRequest.Save(session, ask = false))
        assertFalse(session.dirty)
        assertEquals(outside, files.stored.filterKeys { it in outside }, "no file outside the assembly is written")
        val expected = whole.updatingPart(pin) { it.copy(name = "Axle") }
        val after = ProjectFiles.read(files.readProject("lid/${ProjectFiles.ROOT}"))
        assertEquals(DocumentFormat.encode(expected), DocumentFormat.encode(after))
    }

    @Test
    fun aDocumentsOwnFileStillOpensAsOneFile() = runBlocking {
        files.stored["one.dittocad"] = DocumentFormat.encode(Document.of(SampleModel.document()))
        partFiles.perform(FileRequest.OpenAt("one.dittocad"))
        assertEquals("one", workspace.front?.title)
        assertEquals(SampleModel.document(), workspace.front?.part)
    }

    @Test
    fun theDesktopWritesAProjectWholeAndTakesAwayOnlyItsOwnFilesNoLongerWritten() = runBlocking {
        val folder = Files.createTempDirectory("dittocad-project").toFile()
        try {
            val desktop = DesktopFiles()
            val root = folder.resolve(ProjectFiles.ROOT).path
            folder.resolve(".git").mkdirs()
            folder.resolve(".git/config").writeText("[core]")
            folder.resolve("notes.txt").writeText("mine")
            folder.resolve("other.dittocad").writeText(DocumentFormat.encode(Document()))
            val first = Document.of(SampleModel.document())
            desktop.writeProject(root, ProjectFiles.write(first))
            assertEquals(DocumentFormat.encode(first), DocumentFormat.encode(ProjectFiles.read(desktop.readProject(root))))
            val renamed = first.updatingPart(first.parts.single().id) { it.copy(name = "Lid") }
            desktop.writeProject(root, ProjectFiles.write(renamed))
            assertEquals(DocumentFormat.encode(renamed), DocumentFormat.encode(ProjectFiles.read(desktop.readProject(root))))
            assertEquals(
                setOf(".git", ProjectFiles.nameOf("Lid", first.parts.single().id.value), "notes.txt", "other.dittocad", ProjectFiles.ROOT),
                folder.list()?.toSet(),
                "the old part's directory is gone; what is not the project's stays",
            )
            assertEquals("[core]", folder.resolve(".git/config").readText())
            val piece = folder.walkTopDown().first { it.name == ProjectFiles.PART }
            assertEquals(File(root).path, desktop.projectOf(piece.path), "a piece finds its project's own file above it")
            val opened = desktop.openPiece(root, piece.path)
            assertEquals(renamed.parts.single().id.value, opened.head)
            val pieceSaved = ProjectPieces.write(opened.document, opened.piece, ProjectFiles.ROOT)
            desktop.writeProject(root, pieceSaved.files, ProjectPieces.stale(opened.piece, pieceSaved.files.keys))
            assertEquals(DocumentFormat.encode(renamed), DocumentFormat.encode(ProjectFiles.read(desktop.readProject(root))))
            assertEquals("mine", folder.resolve("notes.txt").readText())
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun theDesktopCreatesProjectsWithAndWithoutGitAndSupportsBothRootFileStyles() = runBlocking {
        val base = Files.createTempDirectory("dittocad-project-create").toFile()
        try {
            val desktop = DesktopFiles()
            val doc = Document.of(SampleModel.document())

            val withGitDir = base.resolve("with-git").apply { mkdirs() }
            val withGitRoot = withGitDir.resolve(ProjectFiles.ROOT).path
            desktop.writeProject(withGitRoot, ProjectFiles.write(doc), git = ProjectGitSetup())
            assertTrue(withGitDir.resolve(".git").isDirectory, "git init creates .git")
            assertTrue("*.writing" in withGitDir.resolve(".gitignore").readLines().map(String::trim))
            assertEquals(DocumentFormat.encode(doc), DocumentFormat.encode(ProjectFiles.read(desktop.readProject(withGitRoot))))

            val noGitDir = base.resolve("no-git").apply { mkdirs() }
            val noGitRoot = noGitDir.resolve(ProjectFiles.ROOT).path
            desktop.writeProject(noGitRoot, ProjectFiles.write(doc), git = null)
            assertFalse(noGitDir.resolve(".git").exists(), "unchecked git init creates no .git")
            assertEquals(DocumentFormat.encode(doc), DocumentFormat.encode(ProjectFiles.read(desktop.readProject(noGitRoot))))

            val namedDir = base.resolve("named-style").apply { mkdirs() }
            val namedRoot = namedDir.resolve("Bracket.dittocad").path
            desktop.writeProject(namedRoot, ProjectFiles.write(doc, root = "Bracket.dittocad"), git = ProjectGitSetup())
            assertTrue(namedDir.resolve(".git").isDirectory, "named project initializes git")
            assertTrue(ProjectFiles.saysProject(namedDir.resolve("Bracket.dittocad").readText()))
            assertEquals("Bracket", projectTitleOf(namedRoot))
            assertEquals(
                DocumentFormat.encode(doc),
                DocumentFormat.encode(ProjectFiles.read(desktop.readProject(namedRoot), root = "Bracket.dittocad")),
            )

            val existingRepo = base.resolve("existing-repo").apply { mkdirs() }
            val init = ProcessBuilder("git", "init").directory(existingRepo).redirectErrorStream(true).start()
            assertEquals(0, init.waitFor(), "git init existing repo")
            val subDir = existingRepo.resolve("parts/clamp").apply { mkdirs() }
            val subRoot = subDir.resolve(ProjectFiles.ROOT).path
            desktop.writeProject(subRoot, ProjectFiles.write(doc), git = null)
            assertFalse(subDir.resolve(".git").exists(), "no nested .git inside existing repository")
            assertTrue(existingRepo.resolve(".git").isDirectory, "existing repository stays intact")
            assertEquals(existingRepo.canonicalPath, DesktopGitBackend().findRepoRoot(subDir.path))
            assertEquals(DocumentFormat.encode(doc), DocumentFormat.encode(ProjectFiles.read(desktop.readProject(subRoot))))
        } finally {
            base.deleteRecursively()
        }
    }
}
