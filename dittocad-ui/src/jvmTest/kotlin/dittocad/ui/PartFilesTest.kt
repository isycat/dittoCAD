package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ImportedFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.exchange.MeshFiles
import dittocad.model.exchange.MeshForm
import dittocad.model.exchange.MeshSettings
import dittocad.model.exchange.SketchDxf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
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

        override suspend fun pickText(title: String, kind: String, extensions: List<String>): PickedText? =
            picked?.let { PickedText(it, stored.getValue(it)) }

        override suspend fun read(place: String): OpenedFile =
            stored[place]?.let { OpenedFile(place.substringBeforeLast('.'), it, place, FileForm.of(place)) }
                ?: throw FileFailure("$place is not there any more")

        val bytes = mutableMapOf<String, ByteArray>()

        /** The forms the save dialog offered last, the first suggested. */
        var offered: List<FileForm> = emptyList()

        override suspend fun choose(name: String, forms: List<FileForm>): SaveChoice? {
            offered = forms
            return chosen?.let { SaveChoice(it, withDocument = carrying) }
        }

        /** Whether the save dialog hands back STEP with the dittoCAD document chosen for a .step. */
        var carrying = false

        /** The folder the folder dialog hands back. */
        var folder: String? = null

        override suspend fun chooseFolder(title: String): String? = folder

        override fun placeIn(folder: String, name: String, form: FileForm): String = "$folder/$name.${form.extension}"

        override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile? {
            val at = place ?: chosen ?: return null
            this.bytes[at] = bytes
            stored[at] = bytes.decodeToString()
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
    fun anOpenedFileShowsInATabOfItsOwnAndOpeningItAgainShowsThatTab() = runBlocking {
        files.stored["lid.dittocad"] = DocumentFormat.encode(Document.of(SampleModel.document()))
        workspace.openStart()
        files.picked = "lid.dittocad"
        partFiles.perform(FileRequest.Open)
        assertEquals(listOf(SampleModel.TITLE, "lid"), workspace.documents.map { it.title })
        assertEquals(3, workspace.tabs.size, "it opened in a tab of its own, the start page's kept")
        assertEquals(SampleModel.document(), workspace.front?.part)
        workspace.show(workspace.tabs.first())
        partFiles.perform(FileRequest.OpenRecent("lid.dittocad"))
        assertEquals("lid", workspace.front?.title)
        assertEquals(3, workspace.tabs.size, "a file already open is shown, not opened twice")
        assertEquals(listOf("lid.dittocad"), Workspace(sample, preferences, files).files?.recent, "recent files are kept")
    }

    /**
     * Save as offers .dittocad and .stepx side by side, as the save dialog's types; saved as .stepx, the part is that
     * document, and Save writes it back there without asking (report 297).
     */
    @Test
    fun saveAsOffersStepxAsADocumentAndSaveKeepsIt() = runBlocking {
        files.chosen = "lid.stepx"
        partFiles.perform(FileRequest.Save(sample, ask = true))
        assertEquals(listOf(FileForm.PART, FileForm.STEPX, FileForm.STEP), files.offered)
        assertEquals("lid.stepx", sample.place)
        assertTrue(
            dittocad.exchange.step.EmbeddedDocument.read(dittocad.exchange.step.StepFile.parse(files.stored.getValue("lid.stepx"))) != null,
        )
        files.chosen = null
        sample.view.select(Selection.Empty)
        sample.update(sample.part.features.first().id) { it.copy(name = "renamed") }
        partFiles.perform(FileRequest.Save(sample, ask = false))
        assertTrue("renamed" in files.stored.getValue("lid.stepx"), "saved in place, as .stepx, without asking")
        assertEquals(listOf(FileForm.PART, FileForm.STEPX, FileForm.STEP), files.offered, "nothing asked again")
    }

    /**
     * Owner, 2026-11-26 (UX-28): Save as offers STEP too. A .step saved plain holds the geometry alone, and the part
     * keeps the file it had; saved with STEP with the dittoCAD document chosen, the .step carries it and is the part's file.
     */
    @Test
    fun saveAsOffersStepPlainOrCarryingTheDocument() = runBlocking {
        val was = sample.place
        files.chosen = "lid.step"
        partFiles.perform(FileRequest.Save(sample, ask = true))
        val plain = dittocad.exchange.step.StepFile.parse(files.stored.getValue("lid.step"))
        assertEquals(null, dittocad.exchange.step.EmbeddedDocument.read(plain), "plain STEP: the geometry alone")
        assertEquals(was, sample.place, "the part keeps its own file")
        files.chosen = "lid with document.step"
        files.carrying = true
        partFiles.perform(FileRequest.Save(sample, ask = true))
        val carried = dittocad.exchange.step.StepFile.parse(files.stored.getValue("lid with document.step"))
        assertTrue(dittocad.exchange.step.EmbeddedDocument.read(carried) != null, "the document carried in the .step")
        assertEquals("lid with document.step", sample.place, "and it is the part's file now")
    }

    /** [request], answering the question whether a .step carrying a document opens as it with [asDocument]. */
    private fun answering(asDocument: Boolean?, request: FileRequest) = runBlocking {
        val job = launch { partFiles.perform(request) }
        while (workspace.stepOpenings.asking == null && job.isActive) yield()
        workspace.stepOpenings.asking?.answer?.complete(asDocument)
        job.join()
    }

    /**
     * A .step that carries the dittoCAD document, as a .stepx renamed to publish it, asks whether it opens as the
     * document or as STEP; as the document, Save writes it back as .step with the document inside (report 299).
     */
    @Test
    fun aStepCarryingTheDocumentOpensAsEitherAndSavesBackWithIt() {
        files.stored["kept.step"] = dittocad.model.exchange.StepDocuments.write(
            Document.of(SampleModel.document()),
            "kept",
            dittocad.model.evaluation.Evaluator(),
            "2026-11-11T00:00:00",
            embed = true,
        )
        val opened = workspace.documents.size
        answering(null, FileRequest.OpenAt("kept.step"))
        assertEquals(opened, workspace.documents.size, "cancelled, nothing opened")
        answering(false, FileRequest.OpenAt("kept.step"))
        val asStep = checkNotNull(workspace.front)
        assertEquals(null, asStep.place, "its solids alone, saved where the user says")
        assertTrue(asStep.part.features.all { it.definition is dittocad.model.document.ImportedFeature })
        workspace.close(Tab.Part(asStep))
        answering(true, FileRequest.OpenAt("kept.step"))
        val document = checkNotNull(workspace.front)
        assertEquals("kept.step", document.place)
        assertEquals(SampleModel.document(), document.part, "the document itself")
        document.update(document.part.features.first().id) { it.copy(name = "renamed") }
        runBlocking { partFiles.perform(FileRequest.Save(document, ask = false)) }
        val written = files.stored.getValue("kept.step")
        assertTrue("renamed" in written, "saved back in place")
        assertTrue(
            dittocad.exchange.step.EmbeddedDocument.read(dittocad.exchange.step.StepFile.parse(written)) != null,
            "with the document",
        )
        assertTrue(!document.dirty, "saved")
    }

    /** Files dropped on the window open a tab each, in order; what dittoCAD does not open is passed over. */
    @Test
    fun filesDroppedOpenATabEach() = runBlocking {
        files.stored["lid.dittocad"] = DocumentFormat.encode(Document.of(SampleModel.document()))
        files.stored["base.dittocad"] = DocumentFormat.encode(Document.of(SampleModel.document()))
        partFiles.openDropped(listOf("lid.dittocad", "notes.txt", "base.dittocad"))
        val serving = launch { partFiles.serve() }
        withTimeout(DROP_TIME) { while (workspace.documents.size < 3) delay(10) }
        serving.cancel()
        assertEquals(listOf(SampleModel.TITLE, "lid", "base"), workspace.documents.map { it.title })
        assertEquals(null, partFiles.failure, "the text file passed over, not refused")
        assertEquals(java.io.File("/tmp/a b.step").path, pathOf("file:/tmp/a%20b.step"), "a URI as the system writes it")
        assertEquals("/tmp/c.stp", pathOf("/tmp/c.stp"), "a plain path")
    }

    /** A file the system names to open, as a double click on it does, opens as the Open command would open it (298). */
    @Test
    fun aFileNamedToOpenOpensOnceAndIsRemembered() = runBlocking {
        files.stored["lid.dittocad"] = DocumentFormat.encode(Document.of(SampleModel.document()))
        partFiles.perform(FileRequest.OpenAt("lid.dittocad"))
        partFiles.perform(FileRequest.OpenAt("lid.dittocad"))
        assertEquals(listOf(SampleModel.TITLE, "lid"), workspace.documents.map { it.title }, "opened once")
        assertEquals("lid", workspace.front?.title)
        assertEquals(listOf("lid.dittocad"), partFiles.recent)
        partFiles.perform(FileRequest.OpenAt("gone.dittocad"))
        assertEquals("gone.dittocad is not there any more", partFiles.failure)
    }

    /** Each file opened tells the workspace how long it took, step by step, once its model is handed to the window. */
    @Test
    fun aFileOpenedSaysHowLongEachStepTook() = runBlocking {
        val times = mutableListOf<OpenTime>()
        workspace.opened = { times += it }
        files.stored["lid.dittocad"] = DocumentFormat.encode(Document.of(SampleModel.document()))
        partFiles.perform(FileRequest.OpenAt("lid.dittocad"))
        val time = times.single()
        assertEquals("lid", time.name)
        assertEquals(workspace.front?.scene?.bodies?.size, time.volumes, "every volume meshed counted")
        assertTrue(time.read + time.made + time.meshed <= time.total, "the steps lie within the whole: $time")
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
        assertEquals(listOf(Tab.Start, Tab.Part(sample)), workspace.tabs, "a part without changes closes without asking")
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
    fun aDxfOpensAsAPartOfOneSketchWhichExportsAndImportsAsDxf() = runBlocking {
        val (drawn, centre) = SketchDefinition().addingPoint(10.0, 5.0)
        files.stored["washer.dxf"] = SketchDxf.write(drawn.addingCurve { SketchCurve.Circle(it, centre, 4.0) }.first, null, "washer")
        files.picked = "washer.dxf"
        partFiles.perform(FileRequest.Open)
        assertEquals(null, partFiles.failure)
        val opened = checkNotNull(workspace.front)
        assertEquals(null, opened.place, "a drawing is saved as a part where the user says")
        val sketch = opened.part.features.single()
        val circle = (sketch.definition as SketchFeature).sketch.curves.single() as SketchCurve.Circle
        assertEquals(4.0, circle.radius)
        opened.view.sketch.open(sketch.id)
        files.chosen = "again.dxf"
        assertTrue(workspace.runCommand(SketchCommands.EXPORT_DXF))
        partFiles.perform(FileRequest.ExportSketch(opened, sketch.id))
        assertTrue(checkNotNull(files.stored["again.dxf"]).startsWith("999\ndittoCAD washer: millimetres"))
        files.picked = "again.dxf"
        partFiles.perform(FileRequest.ImportSketch(opened, sketch.id))
        assertEquals(null, partFiles.failure)
        assertEquals(2, (opened.part.feature(sketch.id).definition as SketchFeature).sketch.curves.size, "added to the sketch")
        files.stored["broken.dxf"] = "not a drawing"
        files.picked = "broken.dxf"
        partFiles.perform(FileRequest.ImportSketch(opened, sketch.id))
        assertTrue(checkNotNull(partFiles.failure).startsWith("broken.dxf could not be read as DXF"))
    }

    @Test
    fun aPartExportedAsAMeshIsStillToBeSavedAndAMeshDoesNotOpen() = runBlocking {
        files.chosen = "bracket.stl"
        partFiles.perform(FileRequest.ExportMesh(sample, MeshForm.STL))
        assertEquals(null, partFiles.failure)
        assertTrue(checkNotNull(files.bytes["bracket.stl"]).size > 84, "a binary STL of the bracket's triangles")
        files.chosen = "bracket.3mf"
        partFiles.perform(FileRequest.ExportMesh(sample, MeshForm.THREE_MF))
        assertEquals("PK", checkNotNull(files.bytes["bracket.3mf"]).copyOf(2).decodeToString())
        files.chosen = "bracket.obj"
        partFiles.perform(FileRequest.ExportMesh(sample, MeshForm.OBJ))
        assertTrue(checkNotNull(files.stored["bracket.obj"]).startsWith("# dittoCAD"))
        assertEquals(null, sample.place, "a mesh cannot hold the part: it is still to be saved")
        assertFalse(listOf("stl", "3mf", "obj").any { it in FileForm.OPENED }, "the picker offers only what opens")
        files.picked = "bracket.stl"
        partFiles.perform(FileRequest.Open)
        assertEquals("bracket is a mesh, which dittoCAD writes for printing", partFiles.failure)
    }

    @Test
    fun aFilePerVolumeGoesInTheFolderChosenEachNamedForItsVolume() = runBlocking {
        workspace.meshExporting.change(MeshSettings(files = MeshFiles.PER_VOLUME))
        files.folder = "prints"
        partFiles.perform(FileRequest.ExportMesh(sample, MeshForm.THREE_MF))
        assertEquals(null, partFiles.failure)
        val written = files.bytes.keys.filter { it.startsWith("prints/") }
        val volumes = sample.evaluation.bodies.size
        assertEquals(volumes, written.size, written.toString())
        assertTrue(written.all { it.endsWith(".3mf") })
        assertEquals(MeshSettings(files = MeshFiles.PER_VOLUME), MeshExporting(preferences).settings, "kept between runs")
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
        assertTrue(opened.part.features.all { it.definition is ImportedFeature }, "each solid an imported feature")
        assertEquals(sample.evaluation.bodies.size, opened.evaluation.bodies.size)
        files.chosen = "bracket.stepx"
        partFiles.perform(FileRequest.Save(opened, ask = true, form = FileForm.STEPX))
        assertEquals("bracket.stepx", opened.place)
        assertFalse(opened.dirty)
        opened.update(opened.part.features.first().id) { it.copy(name = "Bought bracket") }
        files.chosen = null
        partFiles.perform(FileRequest.Save(opened, ask = false))
        files.picked = "bracket.stepx"
        workspace.close(Tab.Part(opened))
        partFiles.perform(FileRequest.Open)
        assertEquals("Bought bracket", checkNotNull(workspace.front).part.features.first().name, "the document came back from the .stepx")
        assertEquals("bracket.stepx", checkNotNull(workspace.front).place)
    }
}

private const val DROP_TIME = 30_000L
