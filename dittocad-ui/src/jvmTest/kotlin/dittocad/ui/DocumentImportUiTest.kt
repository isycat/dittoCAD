package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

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

        override suspend fun choose(name: String, forms: List<FileForm>): String? = null

        override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile? = null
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
}
