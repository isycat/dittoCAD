package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.exchange.step.Embedded
import dittocad.exchange.step.EmbeddedDocument
import dittocad.exchange.step.StepFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Writing other programs' forms is one Export entry in the File menu, a dialog listing STEP, STL, 3MF and DXF; none
 * sits beside Save as (report 296).
 */
@OptIn(ExperimentalTestApi::class)
class ExportDialogTest {
    /** Files written are kept by the form they were written in. */
    private class Written : DocumentFiles {
        val forms = mutableListOf<FileForm>()
        val texts = mutableListOf<String>()

        override suspend fun pick(): OpenedFile? = null

        override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile {
            forms += form
            texts += bytes.decodeToString()
            return SavedFile(name, "$name.${form.extension}")
        }
    }

    private val files = Written()
    private val session = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(session, documentFiles = files)

    @Test
    fun theFileMenuHasOneExportAndNoSaveAsForOtherPrograms() {
        val file = Commands.MENU.first().mapNotNull { id -> workspace.commands.firstOrNull { it.id == id }?.title }
        assertTrue("Export…" in file, file.toString())
        assertTrue(file.none { it.startsWith("Save as STEP…") || "STL" in it || "3MF" in it || "DXF" in it }, file.toString())
        assertTrue(Commands.MENU.flatten().none { it == SketchCommands.EXPORT_DXF }, "DXF is exported through the dialog")
    }

    @Test
    fun theDialogWritesTheFormChosenAndOffersDxfOnlyWithASketch() = runComposeUiTest {
        setContent { App(workspace) }
        assertTrue(workspace.runCommand(Commands.EXPORT))
        waitForIdle()
        onNode(hasTestTag(EXPORT_DIALOG)).assertExists()
        ExportForm.entries.forEach { onNode(hasTestTag(EXPORT_FORM + it.name)).assertExists() }
        // No sketch is open or selected: DXF, which holds one, says so and is not offered.
        onNode(hasText("open or select the sketch to export", substring = true)).assertExists()
        onNode(hasTestTag(EXPORT_FORM + ExportForm.DXF.name)).assertIsNotEnabled()
        onNode(hasTestTag(EXPORT_FORM + ExportForm.STL.name)).performClick()
        onNode(hasText("Export…") and hasAnyAncestorTag(EXPORT_DIALOG)).performClick()
        waitUntil(timeoutMillis = HANDED_OFF) { files.forms.isNotEmpty() }
        assertEquals(listOf(FileForm.STL), files.forms)
        assertNull(workspace.exporting, "the dialog closed")
        assertEquals(ExportForm.STL, workspace.lastExport, "chosen first next time")
    }

    private fun hasAnyAncestorTag(tag: String) = androidx.compose.ui.test.hasAnyAncestor(hasTestTag(tag))

    /**
     * Export › STEP offers to carry the dittoCAD document, off at first, with a warning of what that shares; checked, the
     * .step carries the document as a .stepx does (report 300).
     */
    @Test
    fun aStepExportCarriesTheDocumentOnlyWhenAsked() = runComposeUiTest {
        setContent { App(workspace) }
        assertTrue(workspace.runCommand(Commands.EXPORT))
        waitForIdle()
        onNode(hasTestTag(EXPORT_FORM + ExportForm.STEP.name)).performClick()
        onNode(hasTestTag(EXPORT_DOCUMENT)).assertExists()
        onNode(hasContentDescription(DOCUMENT_WARNING)).assertExists()
        onNode(hasText("Export…") and hasAnyAncestorTag(EXPORT_DIALOG)).performClick()
        waitUntil(timeoutMillis = HANDED_OFF) { files.texts.size == 1 }
        assertNull(EmbeddedDocument.read(StepFile.parse(files.texts[0])), "plain at first")
        assertTrue(workspace.runCommand(Commands.EXPORT))
        waitForIdle()
        onNode(hasTestTag(EXPORT_DOCUMENT)).performClick()
        onNode(hasText("Export…") and hasAnyAncestorTag(EXPORT_DIALOG)).performClick()
        waitUntil(timeoutMillis = HANDED_OFF) { files.texts.size == 2 }
        assertEquals(listOf(FileForm.STEP, FileForm.STEP), files.forms)
        assertTrue(EmbeddedDocument.read(StepFile.parse(files.texts[1])) is Embedded.Current, "it carries the document")
        assertTrue(workspace.exportsDocument, "kept for the next export")
    }
}

/**
 * How long a test waits for work handed to another thread, such as writing a file: it goes on the moment the work is
 * done, so only work never done waits this long, and no machine's load makes a test fail by it.
 */
internal const val HANDED_OFF = 120_000L
