package dittocad.desktop

import dittocad.exchange.mesh.MeshUnit
import dittocad.model.document.PartId
import dittocad.model.exchange.MeshDetail
import dittocad.model.exchange.MeshForm
import dittocad.ui.Commands
import dittocad.ui.ExportForm
import dittocad.ui.Selection
import dittocad.ui.Slicer
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

internal const val SEND_TO_SLICER_CHECK = "send-to-slicer"

/**
 * `send-to-slicer`: a box picked whole, Export mesh opens the export dialog with the mesh forms alone and their settings;
 * then, the mesh set to Custom with a longest side and counted in inches, Send to slicer sends it to a slicer whose
 * command copies the file it is given into a folder of the check's own (a copy on Windows, cp elsewhere; no slicer is
 * started), and the copy is a 3MF in inches holding the box, named for its part.
 */
internal fun UiRun.sendToSlicer(): String {
    val (session, _) = boxDocument()
    val part = step("picking the part whole") {
        session.view.enterPart(null)
        val part = session.document.parts.single()
        session.view.select(Selection.Part(part.id))
        part
    }
    exportMeshOffers(part.id)
    val received = checkFolder("slicer-check").toFile()
    val copy = File(received, "received.3mf")
    val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")
    val command = if (windows) "cmd /c copy /y \"\$file\" \"${copy.absolutePath}\"" else "cp \"\$file\" \"${copy.absolutePath}\""
    val slicer = Slicer("Check slicer", command, MeshForm.THREE_MF)
    step("adding the check's slicer and choosing it") {
        val slicers = workspace.slicers
        slicers.add()
        slicers.edit(slicers.entries.lastIndex, slicer)
        slicers.choose(slicer)
        if (slicers.found(slicer) != true) fail("$name: the check slicer's program, ${command.substringBefore(' ')}, is not found")
        workspace.meshExporting.change(
            workspace.meshExporting.settings.copy(detail = MeshDetail.CUSTOM, longestSide = "5 mm", unit = MeshUnit.INCH),
        )
    }
    val before = slicers.started
    step("Send to slicer") { if (!workspace.runCommand(Commands.SEND_TO_SLICER)) fail("$name: Send to slicer does not run on a part") }
    // From the frame it is asked in, the window says it is meshing, until the file is sent (UX-44).
    frame("the frame Send to slicer is asked in")
    val meshing = step("what the window says") { textsByLayer.values.flatten().firstOrNull { it.startsWith(MESHING) } }
    // Said nothing of only where the meshing is over by then: the file handed to a slicer started since, which may not
    // have copied it yet.
    val sent = step("whether a slicer was started") { slicers.started !== before }
    if (meshing == null && !sent) fail("$name: Send to slicer asked, the window says nothing of meshing")
    received(copy, before)
    val triangles = sentBox(copy, part.name)
    received.deleteRecursively()
    val said = meshing?.let { "said \"$it\" as it was asked and " } ?: "had sent it by the frame it was asked in and "
    return "Export mesh offered the meshes alone for the part; Send to slicer ${said}gave the slicer a 3MF in inches of ${part.name}, " +
        "$triangles triangles with sides bound to 5 mm"
}

/**
 * What is picked sent to a slicer the check adds, which copies the 3MF it is given: the copy, in millimetres, in a check
 * folder of its own; null where Send to slicer does not run on what is picked.
 */
internal fun UiRun.sendPicked(): File? {
    val received = checkFolder("slicer-sent").toFile()
    val copy = File(received, "received.3mf")
    val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")
    val command = if (windows) "cmd /c copy /y \"\$file\" \"${copy.absolutePath}\"" else "cp \"\$file\" \"${copy.absolutePath}\""
    val slicer = Slicer("Check slicer", command, MeshForm.THREE_MF)
    step("adding the check's slicer and choosing it") {
        val slicers = workspace.slicers
        slicers.add()
        slicers.edit(slicers.entries.lastIndex, slicer)
        slicers.choose(slicer)
        workspace.meshExporting.change(workspace.meshExporting.settings.copy(unit = MeshUnit.MILLIMETRE))
    }
    val before = slicers.started
    if (!step("Send to slicer") { workspace.runCommand(Commands.SEND_TO_SLICER) }) return null
    received(copy, before)
    return copy
}

/**
 * Waits for the check's slicer, started after [before], to end, and fails unless it was given a file it copied to
 * [copy]: the window hands the file over and goes on, as a slicer stays open, so its end is waited for, never a time.
 */
private fun UiRun.received(copy: File, before: Process?) {
    val notice = { workspace.notices.of(workspace.shown)?.text }
    if (!settles("the slicer started") {
            slicers.started !== before
        }
    ) {
        fail("$name: the slicer was never started, and the window has nothing left to do (${notice()})")
    }
    HangGuard.waitingFor({ "the check's slicer to end" }) { checkNotNull(slicers.started).waitFor() }
    if (!(copy.isFile && copy.length() > 0)) fail("$name: the slicer was given no file (${notice()})")
}

/** Export mesh on [part] picked whole opens the export dialog for it, offering the mesh forms alone; closed again. */
private fun UiRun.exportMeshOffers(part: PartId) {
    val exporting = step("Export mesh on the part") {
        if (!workspace.runCommand(Commands.EXPORT_MESH)) fail("$name: Export mesh does not run on a part picked whole")
        workspace.exporting ?: fail("$name: Export mesh opened no export dialog")
    }
    frame("the export dialog")
    if (exporting.forms != ExportForm.MESHES) fail("$name: Export mesh of a part offers ${exporting.forms}, not the meshes alone")
    if (exporting.parts != setOf(part)) fail("$name: Export mesh exports ${exporting.parts}, not the part picked")
    step("closing the dialog") { workspace.exporting = null }
}

/** The triangles of the 3MF [copy], checked to be in inches and to hold an object named for [part], its sides bound. */
private fun UiRun.sentBox(copy: File, part: String): Int {
    val model = ZipFile(copy).use { zip ->
        val entry = zip.getEntry("3D/3dmodel.model") ?: fail("$name: the file sent is not a 3MF")
        zip.getInputStream(entry).readBytes().decodeToString()
    }
    if ("unit=\"inch\"" !in model) fail("$name: the file sent is not counted in inches")
    if ("name=\"$part" !in model) fail("$name: the file sent has no object named for $part")
    val triangles = Regex("<triangle ").findAll(model).count()
    // A 60 by 40 by 20 mm box with sides no longer than 5 mm needs far more than the 12 triangles of a box meshed plainly.
    if (triangles <= PLAIN_BOX) fail("$name: the box was sent as $triangles triangles, its sides not bound to 5 mm")
    return triangles
}

private const val PLAIN_BOX = 12
private const val MESHING = "Meshing"
