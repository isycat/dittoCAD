package dittocad.desktop

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.ui.FileRequest
import dittocad.ui.PartFiles
import dittocad.ui.Session
import dittocad.ui.Tab
import kotlinx.coroutines.runBlocking
import java.awt.event.KeyEvent
import java.io.File
import java.nio.file.Files

internal const val SAVE_AND_OPEN_CHECK = "save-and-open"

/**
 * `save-and-open` (milestone M2, open and save): a .dittocad file of a block 10 mm deep opened in a tab of its own; the
 * block made 25 mm deep and Ctrl+S pressed: the file holds the block 25 mm deep and the tab is saved. Closed and opened
 * again, the block is 25 mm deep and nothing is unsaved. The run's model is in front again.
 */
internal fun UiRun.saveAndOpen(): String {
    val before = workspace.shown
    val files = checkNotNull(workspace.files) { "The desktop opens files" }
    val file = File(Files.createTempDirectory("save-and-open").toFile(), "kept.dittocad")
    step("writing the block's file") { file.writeText(DocumentFormat.encode(block(FIRST))) }
    val opened = openedFrom(files, file)
    if (!settles("the block drawn $FIRST mm deep") { depthOf(opened) == FIRST }) {
        fail("$name: the file opened is ${depthOf(opened)} mm deep")
    }
    step("the block made $SAVED mm deep") {
        opened.changeDocument(
            opened.document.updatingPart(opened.part.id) { p ->
                p.updating(p.features.first().id) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "$SAVED mm")) }
            },
        )
    }
    if (!step("unsaved") { opened.dirty }) fail("$name: the block changed, the tab is not unsaved")
    ctrlHeld = true
    key(KeyEvent.VK_S, what = "Ctrl+S")
    ctrlHeld = false
    if (!settles("the tab saved") { !opened.dirty }) fail("$name: Ctrl+S left the tab unsaved: ${files.failure}")
    val written = step("reading the file") { depthIn(DocumentFormat.decode(file.readText())) }
    if (written != "$SAVED mm") fail("$name: Ctrl+S wrote the block $written deep, not $SAVED mm")
    step("closing its tab") { workspace.close(Tab.Part(opened)) }
    if (!settles("its tab closed") { opened !in workspace.documents }) fail("$name: the saved tab did not close")
    val again = openedFrom(files, file)
    if (!settles("the block drawn $SAVED mm deep") { depthOf(again) == SAVED }) {
        fail("$name: opened again, the block is ${depthOf(again)} mm deep, not $SAVED")
    }
    if (step("unsaved") { again.dirty }) fail("$name: opened again, the tab is unsaved")
    step("closing it, the run's model in front") {
        workspace.close(Tab.Part(again))
        workspace.show(before)
    }
    return "a file of a block $FIRST mm deep opened, made $SAVED mm and saved by Ctrl+S; opened again, $SAVED mm and saved"
}

/** [file] opened as the window opens a recent file, and its tab. */
private fun UiRun.openedFrom(files: PartFiles, file: File): Session {
    step("opening ${file.name}", OPEN_SECONDS) {
        runBlocking { files.perform(FileRequest.OpenAt(file.absolutePath)) }
        files.failure?.let { fail("$name: ${file.name} did not open: $it") }
    }
    return step("its tab") { workspace.documents.firstOrNull { it.place == file.absolutePath } }
        ?: fail("$name: ${file.name} opened no tab")
}

/** How deep [session]'s one volume is drawn, to the millimetre; null where it has none yet. */
private fun UiRun.depthOf(session: Session): Int? = step("measuring the block") {
    session.resultOf(session.part.id).evaluation.bodies.values.singleOrNull()?.bounds?.let { Math.round(it.max.z - it.min.z).toInt() }
}

/** The depth [document]'s block is given. */
private fun depthIn(document: Document) = (document.parts.single().features.single().definition as ExtrudeFeature).distance

/** A document of one part, a block [depth] millimetres deep. */
private fun block(depth: Int) = Document().updatingPart(PartId("P1")) { part ->
    part.copy(name = "Block").adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "$depth mm")).first
}

private const val FIRST = 10
private const val SAVED = 25
private const val OPEN_SECONDS = 120L
