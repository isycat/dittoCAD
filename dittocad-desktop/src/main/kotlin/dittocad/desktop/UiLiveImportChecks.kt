package dittocad.desktop

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.code.kotlin.KotlinScripts
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import dittocad.ui.ADD_BUTTON
import dittocad.ui.ADD_MENU
import dittocad.ui.Commands
import dittocad.ui.FAILURE_CARD
import dittocad.ui.FIND_FILE
import dittocad.ui.FileRequest
import dittocad.ui.IMPORT_FROM_FILE
import dittocad.ui.MAKE_INDEPENDENT_TITLE
import dittocad.ui.PartFiles
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.newDocument
import kotlinx.coroutines.runBlocking
import java.awt.event.KeyEvent
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal const val LIVE_IMPORTS = "live-imports"

private const val STAMP = "2026-01-01T00:00:00Z"
private const val FIRST_DEPTH = 10
private const val WRITTEN_DEPTH = 25
private const val PLATE_DEPTH = 4
private const val PLATE_WRITTEN_DEPTH = 9
private const val FOUND_DEPTH = 30

/** How near a depth drawn must be to the one written, in millimetres; a STEP file keeps its sizes to its own precision. */
private const val DEPTH_NEAR = 1e-6

/**
 * `live-imports`: parts imported from other files, kept linked to them, in a folder of its own made for the check:
 * the hierarchy's plus lists Import from file… and the app menu lists it and Refresh imports; a .dittocad imported into
 * a new document follows its file as soon as the file is written, as a STEP file imported does; the document saved,
 * the source moved and the document opened again, its part shows a failure card with Find the file… and Make
 * independent; the file found where it went is read again; Make independent keeps the part as it stands, linked no more.
 * The tabs it opened are closed again, and the model the run opened is in front.
 */
internal fun UiRun.liveImports(): String {
    val before = workspace.shown
    val folder = checkFolder("live-imports").toFile()
    val files = checkNotNull(workspace.files) { "The desktop opens files" }
    val source = File(folder, "bracket.dittocad").also { it.written(DocumentFormat.encode(block("Bracket", FIRST_DEPTH))) }
    val host = step("a new document") {
        workspace.newDocument()
        workspace.front ?: fail("$name: a new document opened no part")
    }
    offered()

    val bracket = imported(files, host, source)
    if (!settles("the bracket drawn") { deep(host, bracket, FIRST_DEPTH) }) {
        fail("$name: the bracket imported is not ${FIRST_DEPTH}mm deep: ${measured(host, bracket)}")
    }
    writtenWatched(source, DocumentFormat.encode(block("Bracket", WRITTEN_DEPTH)))
    if (!settles("the bracket refreshed from its file written") { deep(host, bracket, WRITTEN_DEPTH) }) {
        fail("$name: the bracket's file written to ${WRITTEN_DEPTH}mm left it ${measured(host, bracket)}mm deep")
    }

    val plateFile = File(folder, "plate.step").also { it.written(plateStep(PLATE_DEPTH)) }
    val plate = imported(files, host, plateFile)
    if (!settles("the plate drawn") { deep(host, plate, PLATE_DEPTH) }) {
        fail("$name: the STEP plate imported is not ${PLATE_DEPTH}mm deep: ${measured(host, plate)}")
    }
    writtenWatched(plateFile, plateStep(PLATE_WRITTEN_DEPTH))
    val plateRefreshed = settles("the plate refreshed from its STEP file written") {
        deep(host, plate, PLATE_WRITTEN_DEPTH)
    }
    if (!plateRefreshed) fail("$name: the plate's STEP file written to ${PLATE_WRITTEN_DEPTH}mm left it ${measured(host, plate)}mm deep")

    val opened = movedAndOpened(files, host, folder, source)
    val moved = File(File(folder, "moved"), source.name)
    moved.written(DocumentFormat.encode(block("Bracket", FOUND_DEPTH)))
    step("finding the file where it went") {
        runBlocking { files.perform(FileRequest.FindImport(opened, source.absolutePath, moved.absolutePath)) }
        files.failure?.let { fail("$name: the file found could not be read: $it") }
    }
    val found = step("the bracket's link") { opened.document.part(bracket).from?.file to files.unreadable.keys }
    if (found.first != moved.absolutePath || found.second.isNotEmpty()) fail("$name: found, the bracket links $found")
    if (!settles("the bracket read where it went") { deep(opened, bracket, FOUND_DEPTH) }) {
        fail("$name: the bracket found where it went is ${measured(opened, bracket)}mm deep, not $FOUND_DEPTH")
    }

    step("making the bracket independent") {
        opened.view.enterPart(null)
        opened.view.select(Selection.Part(bracket))
        if (!workspace.runCommand(Commands.MAKE_INDEPENDENT)) fail("$name: $MAKE_INDEPENDENT_TITLE is not offered for the bracket")
    }
    settled(opened, "the bracket made independent")
    val local = step("the bracket made independent") { opened.document.part(bracket).from to deep(opened, bracket, FOUND_DEPTH) }
    if (local != null to true) {
        fail("$name: made independent, the bracket is linked to ${local.first} and ${measured(opened, bracket)}mm deep")
    }

    backToTheRunsModel(before)
    folder.deleteRecursively()
    return "Import from file… in the plus menu and the app menu; a .dittocad and a STEP file imported, each refreshed as " +
        "its file was written; the source moved: a failure card with $FIND_FILE, the file found and read again; " +
        "$MAKE_INDEPENDENT_TITLE kept the part as it stood"
}

/** The hierarchy's plus lists Import from file…, closed again with Escape; the app menu lists it and Refresh imports. */
private fun UiRun.offered() {
    val plus = step("finding the plus") { nodesTagged(ADD_BUTTON).firstOrNull()?.boundsInRoot }
        ?: fail("$name: the hierarchy shows no plus")
    clickAt(plus.center, "the plus")
    if (!settles("the plus's menu") { addMenuTexts().contains(IMPORT_FROM_FILE) }) {
        fail("$name: the plus's menu does not list $IMPORT_FROM_FILE: ${step("its rows") { addMenuTexts() }}")
    }
    key(KeyEvent.VK_ESCAPE, what = "Escape in the plus's menu")
    val menu = Commands.MENU.flatten()
    if (Commands.IMPORT_DOCUMENT !in menu || Commands.REFRESH_IMPORTS !in menu) {
        fail("$name: the app menu lacks Import from file… or Refresh imports")
    }
}

/** [file] imported into [host] as the plus's Import from file… imports the one picked; the part made. */
private fun UiRun.imported(files: PartFiles, host: Session, file: File): PartId {
    val count = step("counting the imports") { host.document.parts.count { it.from != null } }
    step("importing ${file.name}") {
        runBlocking { files.perform(FileRequest.ImportDocument(host, file.absolutePath)) }
        files.failure?.let { fail("$name: ${file.name} was not imported: $it") }
    }
    val made = step("the part imported") { host.document.parts.filter { it.from != null } }
    if (made.size != count + 1) fail("$name: importing ${file.name} made ${made.size - count} parts")
    if (made.last().from?.file != file.absolutePath) fail("$name: ${file.name} imported links ${made.last().from?.file}")
    return made.last().id
}

/**
 * [host] saved in [folder], [source] moved into a folder beside it and [host] opened again: the part from [source] shows
 * its failure card with Find the file… once picked; the document opened.
 */
private fun UiRun.movedAndOpened(files: PartFiles, host: Session, folder: File, source: File): Session {
    val saved = File(folder, "host.dittocad")
    step("saving the document and moving the bracket's file") {
        saved.written(DocumentFormat.encode(host.document))
        File(folder, "moved").mkdirs()
        Files.move(source.toPath(), File(File(folder, "moved"), source.name).toPath())
    }
    step("opening the document again") {
        runBlocking { files.perform(FileRequest.OpenAt(saved.absolutePath)) }
        files.failure?.let { fail("$name: the document saved did not open: $it") }
    }
    val opened = step("the document opened") { workspace.documents.firstOrNull { it.place == saved.absolutePath } }
        ?: fail("$name: the document saved opened no tab")
    if (!settles("the bracket's file said to be gone") { source.absolutePath in files.unreadable }) {
        fail("$name: the bracket's file moved away is not said to be unreadable: ${step("what is") { files.unreadable }}")
    }
    val bracket = step("the bracket") { opened.document.parts.first { it.from?.file == source.absolutePath }.id }
    step("picking the bracket") {
        opened.view.enterPart(null)
        opened.view.select(Selection.Part(bracket))
    }
    val card = { textsUnder(FAILURE_CARD).containsAll(listOf(FIND_FILE, MAKE_INDEPENDENT_TITLE)) }
    if (!settles("the bracket's failure card", done = card)) {
        fail("$name: the bracket picked shows no failure card with $FIND_FILE and $MAKE_INDEPENDENT_TITLE")
    }
    return opened
}

/** The depth of [part]'s one volume in [session], as last evaluated, read within a step; null where it has none. */
private fun depthOf(session: Session, part: PartId): Double? =
    session.resultOf(part).evaluation.bodies.values.singleOrNull()?.bounds?.let { it.maxZ - it.minZ }

/** Whether [part] in [session] is [depth] millimetres deep, read within a step. */
private fun deep(session: Session, part: PartId, depth: Int) =
    depthOf(session, part)?.let { kotlin.math.abs(it - depth) <= DEPTH_NEAR } == true

/** The depth of [part] in [session], read as a step of its own, for a failure to say. */
private fun UiRun.measured(session: Session, part: PartId) = step("measuring ${part.value}") { depthOf(session, part) }

/** A document of one part, [name], a block [depth] millimetres deep. */
private fun block(name: String, depth: Int) = Document().updatingPart(PartId("P1")) { part ->
    part.copy(name = name).adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "$depth mm")).first
}

/** A plain STEP file of a plate [depth] millimetres deep. */
private fun plateStep(depth: Int) =
    StepDocuments.write(block("Plate", depth), "plate", Evaluator(scripts = KotlinScripts()), STAMP, embed = false)

/** [text] written as the app writes a file: whole beside it, then moved over it, as a watched file is written. */
private fun File.written(text: String) {
    val writing = File("$path.writing")
    writing.writeText(text)
    Files.move(writing.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}

/**
 * [file] written with [text] once the window watches it, and the system's word that it was written heard: what the
 * window does then is its own work, which [settles] waits on.
 */
private fun UiRun.writtenWatched(file: File, text: String) {
    val heard = desktopFiles.watch.heardOf(file)
    desktopFiles.watch.awaitWatched(file)
    file.written(text)
    desktopFiles.watch.awaitHeard(file, heard)
}

/** Every tab opened since [before] closed, and the run's model in front and drawn again. */
private fun UiRun.backToTheRunsModel(before: dittocad.ui.Tab) {
    step("closing the documents opened") {
        workspace.documents.map { dittocad.ui.Tab.Part(it) }.filter { it != before }.forEach(workspace::close)
        workspace.show(before)
    }
    if (!settles("the run's model drawn in front again") { drawn(pictured("the run's model drawn in front again")) }) {
        fail("$name: the run's model is not drawn again once the documents opened are closed")
    }
}

/** What the plus's menu lists, to be read within a [UiRun.step]. */
private fun UiRun.addMenuTexts(): List<String> = nodesTagged(ADD_MENU, prefix = true).flatMap(::nodesUnder).flatMap {
    it.config.getOrNull(SemanticsProperties.Text).orEmpty()
}.map { it.text }
