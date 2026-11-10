package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureDefinition
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Parts opened and saved as the window does, with the platform's pickers answered by the test. */
class PartFilesTest {
    /** Files in memory, by place; the picker hands back [picked], the save dialog [chosen]. */
    private class MemoryFiles : PlacedFiles {
        val stored = mutableMapOf<String, String>()
        var picked: String? = null
        var chosen: String? = null

        override suspend fun pick(): OpenedFile? = picked?.let { read(it) }

        override suspend fun read(place: String): OpenedFile =
            stored[place]?.let { OpenedFile(place.substringBeforeLast('.'), it, place, FileForm.of(place)) }
                ?: throw FileFailure("$place is not there any more")

        override suspend fun write(text: String, name: String, place: String?, form: FileForm): SavedFile? {
            val at = place ?: chosen ?: return null
            stored[at] = text
            return SavedFile(at.substringBeforeLast('.'), at)
        }
    }

    private val files = MemoryFiles()
    private val preferences = RunPreferences()
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample, preferences, files)
    private val partFiles = checkNotNull(workspace.files)

    @Test
    fun savingWritesThePartAsDefinedAndAnUndoBackToItIsUnchanged() = runBlocking {
        assertFalse(sample.dirty, "a part just opened has no changes")
        sample.setParameter("hole", "6 mm")
        assertTrue(sample.dirty)
        files.chosen = "bracket.dittocad"
        assertTrue(workspace.runCommand(Commands.SAVE))
        partFiles.perform(FileRequest.Save(sample, ask = false))
        assertEquals(DocumentFormat.encode(Document.of(sample.part)), files.stored["bracket.dittocad"])
        assertEquals("bracket", sample.title, "the part takes its file's name")
        assertEquals("bracket.dittocad", sample.place)
        assertFalse(sample.dirty)
        sample.undo()
        assertTrue(sample.dirty, "undoing past the save is a change")
        sample.redo()
        assertFalse(sample.dirty, "redoing back to what was saved is not")
        sample.setParameter("hole", "5 mm")
        files.chosen = null
        partFiles.perform(FileRequest.Save(sample, ask = false))
        val hole = DocumentFormat.decode(checkNotNull(files.stored["bracket.dittocad"])).parts.single().parameters.first {
            it.name == "hole"
        }
        assertEquals("5 mm", hole.expression, "saved where it came from, without asking")
        sample.setParameter("hole", "4 mm")
        partFiles.perform(FileRequest.Save(sample, ask = true))
        assertTrue(sample.dirty, "a cancelled save leaves the changes unsaved")
        assertEquals("bracket.dittocad", sample.place)
        assertEquals(listOf("bracket.dittocad"), partFiles.recent)
    }

    @Test
    fun anOpenedFileShowsInTheStartPagesTabAndOpeningItAgainShowsThatTab() = runBlocking {
        files.stored["lid.dittocad"] = DocumentFormat.encode(Document.of(SampleModel.document()))
        workspace.openStart()
        files.picked = "lid.dittocad"
        partFiles.perform(FileRequest.Open)
        assertEquals(listOf(SampleModel.TITLE, "lid"), workspace.documents.map { it.title })
        assertEquals(2, workspace.tabs.size, "it opened in the start page's tab")
        assertEquals(SampleModel.document(), workspace.front?.part)
        workspace.show(workspace.tabs.first())
        partFiles.perform(FileRequest.OpenRecent("lid.dittocad"))
        assertEquals("lid", workspace.front?.title)
        assertEquals(2, workspace.tabs.size, "a file already open is shown, not opened twice")
        assertEquals(listOf("lid.dittocad"), Workspace(sample, preferences, files).files?.recent, "recent files are kept")
    }

    @Test
    fun aFileThatIsGoneOrUnreadableIsReportedAndAGoneOneForgotten() = runBlocking {
        files.stored["gone.dittocad"] = DocumentFormat.encode(Document.of(SampleModel.document()))
        files.picked = "gone.dittocad"
        partFiles.perform(FileRequest.Open)
        files.stored.clear()
        workspace.close(workspace.shown)
        partFiles.perform(FileRequest.OpenRecent("gone.dittocad"))
        assertEquals("gone.dittocad is not there any more", partFiles.failure)
        assertEquals(emptyList(), partFiles.recent)
        files.stored["junk.dittocad"] = "not a part"
        files.picked = "junk.dittocad"
        partFiles.perform(FileRequest.Open)
        assertTrue(checkNotNull(partFiles.failure).startsWith("junk is not a document dittoCAD can read"), partFiles.failure)
        assertEquals(1, workspace.documents.size, "nothing opened")
    }

    @Test
    fun aDocumentOfSeveralPartsAndParametersOfItsOwnOpensWholeAndSavesAsItWas() = runBlocking {
        val pair = Document.of(SampleModel.document()).addingPart("lid").first.withParameter("gap", "2 mm")
        files.stored["pair.dittocad"] = DocumentFormat.encode(pair)
        files.picked = "pair.dittocad"
        partFiles.perform(FileRequest.Open)
        assertEquals(null, partFiles.failure)
        val opened = checkNotNull(workspace.front)
        assertEquals(pair, opened.document, "every part, and the document's parameters")
        assertFalse(opened.view.inPart, "a document of several parts opens as a whole")
        assertFalse(opened.dirty)
        opened.addPart()
        files.chosen = null
        partFiles.perform(FileRequest.Save(opened, ask = false))
        val saved = DocumentFormat.decode(checkNotNull(files.stored["pair.dittocad"]))
        assertEquals(listOf("Part 1", "lid", "Part 2"), saved.parts.map { it.name }, "saved with the part added")
        assertEquals(pair.parameters, saved.parameters)
    }

    @Test
    fun closingAPartWithChangesAsksFirstAndSavingFirstThenClosesIt() = runBlocking {
        workspace.newDocument()
        workspace.requestClose(workspace.shown)
        assertEquals(listOf(Tab.Part(sample)), workspace.tabs, "a part without changes closes without asking")
        sample.setParameter("hole", "6 mm")
        val sampleTab = Tab.Part(sample)
        workspace.requestClose(sampleTab)
        assertEquals(sampleTab, workspace.closing, "a part with changes asks first")
        assertTrue(sampleTab in workspace.tabs)
        files.chosen = "sample.dittocad"
        workspace.closing = null
        partFiles.perform(FileRequest.Save(sample, ask = false, thenClose = true))
        assertFalse(sampleTab in workspace.tabs, "saved, then closed")
        assertTrue(files.stored.containsKey("sample.dittocad"))
    }

    @Test
    fun aStepFileOpensAsItsSolidsAndIsSavedAsAStepxThenInPlace() = runBlocking {
        files.chosen = "bracket.step"
        partFiles.perform(FileRequest.Save(sample, ask = true, form = FileForm.STEP))
        assertEquals(null, partFiles.failure)
        val step = checkNotNull(files.stored["bracket.step"])
        assertTrue(step.startsWith("ISO-10303-21;"), "a STEP file")
        assertEquals(null, sample.place, "a plain STEP file cannot hold the part: it is still to be saved")
        files.picked = "bracket.step"
        partFiles.perform(FileRequest.Open)
        assertEquals(null, partFiles.failure)
        val opened = checkNotNull(workspace.front)
        assertEquals(null, opened.place, "geometry alone is saved where the user says")
        assertTrue(opened.part.features.single().definition is FeatureDefinition.Imported)
        assertEquals(sample.evaluation.bodies.size, opened.evaluation.bodies.size)
        files.chosen = "bracket.stepx"
        partFiles.perform(FileRequest.Save(opened, ask = true, form = FileForm.STEPX))
        assertEquals("bracket.stepx", opened.place)
        assertFalse(opened.dirty)
        opened.update(opened.part.features.single().id) { it.copy(name = "Bought bracket") }
        files.chosen = null
        partFiles.perform(FileRequest.Save(opened, ask = false))
        files.picked = "bracket.stepx"
        workspace.close(Tab.Part(opened))
        partFiles.perform(FileRequest.Open)
        assertEquals("Bought bracket", checkNotNull(workspace.front).part.features.single().name, "the document came back from the .stepx")
        assertEquals("bracket.stepx", checkNotNull(workspace.front).place)
    }
}
