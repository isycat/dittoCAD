package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Architecture
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.PictureAsPdf

/** The commands for drawings: a new one of the part being edited, and the drawing in front written as PDF, DXF or SVG. */
object DrawingCommands {
    const val NEW_DRAWING = "drawing.new"
    const val EXPORT_PDF = "drawing.export-pdf"
    const val EXPORT_DXF = "drawing.export-dxf"
    const val EXPORT_SVG = "drawing.export-svg"

    private val FILE: String get() = Language.spoken.file()
    private val PART: String get() = Language.spoken.part()

    /** Whether a drawing's tab is in front, with the drawing made, and the platform can write files. */
    private fun Workspace.drawingShown(): Boolean =
        files != null && (shown as? Tab.Drawing)?.let { it.session.drawn(it.drawing) != null } == true

    /** Writes the drawing in front as [form], where the user chooses. */
    private fun Workspace.exportDrawing(form: FileForm) {
        val tab = shown as? Tab.Drawing ?: return
        checkNotNull(files).request(FileRequest.ExportDrawing(tab.session, tab.drawing, form))
    }

    val ALL: List<Command> get() = listOf(
        // A drawing of the part being edited, in the same document, in a tab of its own.
        Command(NEW_DRAWING, Language.spoken.newDrawing(), PART, Icons.Outlined.Architecture, available = { it.front != null }) {
            checkNotNull(it.front).let { session -> it.openDrawing(session, session.addDrawing()) }
        },
        Command(EXPORT_PDF, Language.spoken.exportDrawingAsPdf(), FILE, Icons.Outlined.PictureAsPdf, available = { it.drawingShown() }) {
            it.exportDrawing(FileForm.PDF)
        },
        Command(EXPORT_DXF, Language.spoken.exportDrawingAsDxf(), FILE, Icons.Outlined.IosShare, available = { it.drawingShown() }) {
            it.exportDrawing(FileForm.DXF)
        },
        Command(EXPORT_SVG, Language.spoken.exportDrawingAsSvg(), FILE, Icons.Outlined.Image, available = { it.drawingShown() }) {
            it.exportDrawing(FileForm.SVG)
        },
    )
}
