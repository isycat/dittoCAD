package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.evaluation.Evaluation
import dittocad.model.exchange.MeshFile
import dittocad.model.exchange.MeshForm
import dittocad.model.exchange.MeshSettings
import dittocad.model.exchange.OpenedStep
import dittocad.model.exchange.PrintMeshes
import dittocad.model.exchange.WrittenStep

/*
 * STEP read and written, and meshes written, away from the window, so it never stops the interface while a file of any size goes through:
 * on the desktop on a thread of its own, in the browser in a Web Worker of its own. Both fail as the work itself does,
 * with a StepException for the STEP, an IllegalArgumentException for a dittoCAD document in it that cannot be read.
 */

/** [document] as a STEP file titled [title], stamped [timestamp], with the document embedded when [embed], and what it leaves out. */
internal expect suspend fun writeStep(document: Document, title: String, timestamp: String, embed: Boolean): WrittenStep

/** The F3D archive [bytes], read as [file]. */
internal expect suspend fun readF3d(bytes: ByteArray, file: String): OpenedStep

/** The STEP file [text], read as [file]. */
internal expect suspend fun readStep(text: String, file: String, asDocument: Boolean = true): OpenedStep

/**
 * A mesh asked of a document: its [form], how finely and in what files, [settings], and of which [parts], every part
 * where null; each part's evaluation as the window has it, [evaluated], where it has it, and the volumes' meshes [kept]
 * from before. Where the platform meshes here, the volumes' meshes made come back as [meshes], to keep.
 */
internal class MeshWanted(
    val form: MeshForm,
    val settings: MeshSettings = MeshSettings(),
    val parts: Set<PartId>? = null,
    val evaluated: ((PartId) -> Evaluation?)? = null,
    val kept: PrintMeshes = PrintMeshes(),
) {
    var meshes: PrintMeshes? = null
}

/** [document]'s volumes meshed for printing as [wanted] asks, titled [title], stamped [timestamp]. */
internal expect suspend fun writeMesh(document: Document, title: String, timestamp: String, wanted: MeshWanted): List<MeshFile>
