package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Owner report 516: a part imported from another document stays linked to it, is refreshed from afar, is not editable
 * but for its parameters, and opens its document.
 */
class DocumentImportUiTest {
    private class Files : PlacedFiles {
        val stored = mutableMapOf<String, String>()
        var picked: String? = null

        override suspend fun pick(): OpenedFile? = picked?.let { read(it) }

        override suspend fun read(place: String): OpenedFile =
            stored[place]?.let { OpenedFile(place.substringBeforeLast('.'), it, place, FileForm.of(place)) }
                ?: throw FileFailure("$place is gone")

        override suspend fun choose(name: String, forms: List<FileForm>): SaveChoice? = null

        override suspend fun chooseFolder(title: String): String? = null

        override fun placeIn(folder: String, name: String, form: FileForm): String = "$folder/$name.${form.extension}"

        override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile? = null

        val written = MutableSharedFlow<String>(extraBufferCapacity = WRITES)

        override fun changes(places: Set<String>): Flow<String> = written.filter { it in places }
    }

    private val files = Files()
    private val session = Session(Document(), "assembly")
    private val workspace = Workspace(session, RunPreferences(), files)
    private val partFiles = checkNotNull(workspace.files)

    private fun bracket(depth: String) = DocumentFormat.encode(
        Document().withParameter("width", "40 mm").updatingPart(PartId("P1")) { part ->
            part.copy(name = "Bracket").adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("width", "20 mm"), depth)).first
        },
    )

    @Test
    fun aPartImportedIsLinkedRefreshedAndNotEditedHere() = runBlocking {
        files.stored["bracket.dittocad"] = bracket("10 mm")
        files.picked = "bracket.dittocad"
        assertTrue(workspace.runCommand(Commands.IMPORT_DOCUMENT))
        partFiles.perform(FileRequest.ImportDocument(session))
        val imported = session.document.parts.last()
        assertEquals("Bracket", imported.name)
        assertEquals("bracket.dittocad", imported.from?.file)
        assertEquals(Selection.Part(imported.id), session.view.selection)
        assertTrue(Commands.OPEN_IMPORTED in workspace.selectionActions().map { it.id }, "its document opens from it")

        // What it is made of is the other document's.
        val before = session.document
        session.changeDocument(
            before.updatingPart(imported.id) {
                it.adding("more", ExtrudeFeature(ProfileDefinition.Circle("2 mm"), "2 mm")).first
            },
        )
        assertEquals(before, session.document, "not editable here")
        // Its parameters are its own to set.
        session.changeDocument(
            before.updatingPart(imported.id) { part ->
                part.copy(parameters = part.parameters.map { it.copy(expression = "60 mm") })
            },
        )
        assertEquals(mapOf("width" to "60 mm"), session.document.part(imported.id).from?.values)

        // Changed in its own document, it is refreshed from afar, the width set here kept.
        files.stored["bracket.dittocad"] = bracket("25 mm")
        assertTrue(Commands.REFRESH_IMPORTS in workspace.commands.filter { it.available(workspace) }.map { it.id })
        partFiles.perform(FileRequest.RefreshImports(session))
        val bounds = session.resultOf(imported.id).evaluation.bodies.values.single().bounds
        assertEquals(25.0, bounds.max.z - bounds.min.z, 1e-9)
        assertEquals(60.0, bounds.max.x - bounds.min.x, 1e-9)
    }

    @Test
    fun aDocumentOfSeveralPartsComesInAsAnAssembly() = runBlocking {
        files.stored["arm.dittocad"] = DocumentFormat.encode(Document().addingPart("Second").first)
        files.picked = "arm.dittocad"
        partFiles.perform(FileRequest.ImportDocument(session))
        val assembly = assertNotNull(session.document.assemblies.singleOrNull())
        assertEquals("arm", assembly.name)
        assertEquals(Selection.Assembly(assembly.id), session.view.selection)
        assertEquals(2, session.document.parts.count { it.assembly == assembly.id && it.from != null })
    }

    private fun depthOf(part: PartId) = session.resultOf(part).evaluation.bodies.values.single().bounds.let { it.max.z - it.min.z }

    private suspend fun importBracket(): PartId {
        files.stored["bracket.dittocad"] = bracket("10 mm")
        files.picked = "bracket.dittocad"
        partFiles.perform(FileRequest.ImportDocument(session))
        return session.document.parts.last().id
    }

    /** Waits, with no bound but the test's own, until [done] holds, the window's work going on meanwhile. */
    private suspend fun until(done: () -> Boolean) = withTimeout(WAIT) {
        while (!done()) yield()
    }

    @Test
    fun importFromFileIsInTheAppMenuBesideRefresh() {
        val menu = Commands.MENU.flatten()
        assertTrue(Commands.IMPORT_DOCUMENT in menu && Commands.REFRESH_IMPORTS in menu)
        assertEquals(IMPORT_FROM_FILE, workspace.commands.single { it.id == Commands.IMPORT_DOCUMENT }.title)
    }

    @Test
    fun aPartIsRefreshedAsSoonAsItsFileIsWritten() = runBlocking {
        val id = importBracket()
        val serving = launch { partFiles.serve() }
        val watching = launch { partFiles.watchImports() }
        files.stored["bracket.dittocad"] = bracket("25 mm")
        // Said until the watch has started to listen.
        until {
            files.written.tryEmit("bracket.dittocad")
            session.document.part(id).features.size == 1 && depthOf(id) == 25.0
        }
        watching.cancel()
        serving.cancel()
    }

    @Test
    fun aPartOfAStepFileIsImportedLinkedAndRefreshed() = runBlocking {
        val shape = { depth: String ->
            Document().updatingPart(PartId("P1")) { part ->
                part.copy(name = "Plate").adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("30 mm", "20 mm"), depth)).first
            }
        }
        files.stored["plate.step"] = writeStep(shape("4 mm"), "plate", STAMP, embed = false).text
        files.picked = "plate.step"
        partFiles.perform(FileRequest.ImportDocument(session))
        val imported = session.document.parts.last()
        assertEquals("plate.step", imported.from?.file)
        assertEquals(4.0, depthOf(imported.id), 1e-6)
        files.stored["plate.step"] = writeStep(shape("9 mm"), "plate", STAMP, embed = false).text
        partFiles.perform(FileRequest.RefreshImports(session))
        assertEquals(9.0, depthOf(imported.id), 1e-6)
    }

    @Test
    fun aMissingFileIsSaidOnItsPartsAndFoundAgain() = runBlocking {
        val id = importBracket()
        val kept = session.document
        files.stored -= "bracket.dittocad"
        partFiles.perform(FileRequest.RefreshImports(session))
        assertEquals(kept, session.document, "the part stays as it was")
        val requested = mutableListOf<FileRequest>()
        val failure = assertNotNull(session.importFailureOf(session.document.part(id), partFiles.unreadable, requested::add))
        assertTrue(failure.what.startsWith(IMPORT_NOT_REFRESHED))
        assertEquals("bracket.dittocad is gone", failure.why)
        assertEquals(listOf(FIND_FILE, MAKE_INDEPENDENT_TITLE), failure.fixes.map { it.label })

        // Found where it went, it is linked there and read again.
        failure.fixes.first().apply()
        files.stored["moved/bracket.dittocad"] = bracket("30 mm")
        files.picked = "moved/bracket.dittocad"
        partFiles.perform(requested.single())
        assertEquals("moved/bracket.dittocad", session.document.part(id).from?.file)
        assertNull(session.importFailureOf(session.document.part(id), partFiles.unreadable, requested::add))
        assertEquals(30.0, depthOf(id), 1e-9)
    }

    @Test
    fun madeIndependentAnImportBecomesAPartOfThisDocumentsOwn() = runBlocking {
        val id = importBracket()
        session.view.select(Selection.Part(id))
        assertTrue(workspace.runCommand(Commands.MAKE_INDEPENDENT))
        val local = session.document.part(id)
        assertNull(local.from)
        assertEquals(1, local.features.size, "it keeps what it held")
        assertEquals(10.0, depthOf(id), 1e-9)
    }

    @Test
    fun aDocumentOpenedIsRefreshedFromItsImportsFiles() = runBlocking {
        val id = importBracket()
        files.stored["assembly.dittocad"] = DocumentFormat.encode(session.document)
        files.stored["bracket.dittocad"] = bracket("40 mm")
        val serving = launch { partFiles.serve() }
        partFiles.perform(FileRequest.OpenAt("assembly.dittocad"))
        val opened = workspace.documents.single { it.place == "assembly.dittocad" }
        until { opened.resultOf(id).evaluation.bodies.values.singleOrNull()?.bounds?.let { it.max.z - it.min.z } == 40.0 }
        serving.cancel()
    }

    /** Files as the browser has them: picked, never read again by a place. */
    private class BrowserFiles : DocumentFiles {
        var picked: OpenedFile? = null

        override suspend fun pick(): OpenedFile? = picked

        override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile? = null
    }

    @Test
    fun inTheBrowserAnImportIsRefreshedByPickingItsFileAgain() = runBlocking {
        val browser = BrowserFiles()
        val here = Session(Document(), "assembly")
        val web = Workspace(here, RunPreferences(), browser)
        val webFiles = checkNotNull(web.files)
        browser.picked = OpenedFile("bracket", bracket("10 mm"), place = null)
        webFiles.perform(FileRequest.ImportDocument(here))
        val id = here.document.parts.last().id
        assertEquals("bracket.dittocad", here.document.part(id).from?.file, "linked by its name, the browser keeping no place")

        // Opened again, it cannot be read by itself: its card asks for the file.
        webFiles.perform(FileRequest.RefreshImports(here))
        assertEquals("bracket.dittocad $PICK_AGAIN", webFiles.unreadable["bracket.dittocad"])
        assertNotNull(here.importFailureOf(here.document.part(id), webFiles.unreadable) {})

        // Refresh imports asks for it, and reads it.
        browser.picked = OpenedFile("bracket", bracket("20 mm"), place = null)
        assertTrue(web.runCommand(Commands.REFRESH_IMPORTS))
        webFiles.perform(FileRequest.RefreshImports(here, asked = true))
        assertTrue(webFiles.unreadable.isEmpty())
        assertEquals(20.0, here.resultOf(id).evaluation.bodies.values.single().bounds.let { it.max.z - it.min.z }, 1e-9)
    }

    private companion object {
        const val WRITES = 8
        const val STAMP = "2026-01-01T00:00:00Z"
        val WAIT = 60.seconds
    }
}
