package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.exchange.MeshForm
import dittocad.model.exchange.OpenedStep

/*
 * STEP read and written, and meshes written, away from the window, so it never stops the interface while a file of any size goes through:
 * on the desktop on a thread of its own, in the browser in a Web Worker of its own. Both fail as the work itself does,
 * with a StepException for the STEP, an IllegalArgumentException for a dittoCAD document in it that cannot be read.
 */

/** [document] as a STEP file titled [title], stamped [timestamp], with the document embedded when [embed]. */
internal expect suspend fun writeStep(document: Document, title: String, timestamp: String, embed: Boolean): String

/** The STEP file [text], read as [file]. */
internal expect suspend fun readStep(text: String, file: String, asDocument: Boolean = true): OpenedStep

/** [document]'s volumes meshed for printing in [form], titled [title], stamped [timestamp]. */
internal expect suspend fun writeMesh(document: Document, title: String, form: MeshForm, timestamp: String): ByteArray
