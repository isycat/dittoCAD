package dittocad.ui

import dittocad.model.document.PartId
import dittocad.model.exchange.MeshForm

/** What a part can be exported as, each a form of file other programs read, with what it holds, and its mesh form where it is a mesh. */
enum class ExportForm(val form: FileForm, val title: String, val holds: String, val mesh: MeshForm? = null) {
    STEP(FileForm.STEP, "STEP", "Exact solids with their faces' names and colours, for any CAD system"),
    STL(FileForm.STL, "STL", "A mesh of every volume, for printing", MeshForm.STL),
    THREE_MF(FileForm.THREE_MF, "3MF", "A mesh of every volume, each an object of its own with its unit, for printing", MeshForm.THREE_MF),
    OBJ(FileForm.OBJ, "OBJ", "A mesh of every volume, each an object of its own, for printing and rendering", MeshForm.OBJ),
    DXF(FileForm.DXF, "DXF", "The curves of a sketch, for drawing and cutting programs"),
    ;

    companion object {
        /** The forms that are meshes. */
        val MESHES: List<ExportForm> = entries.filter { it.mesh != null }
    }
}

/**
 * What the export dialog writes: [session]'s document whole, or, where [parts] are given, those parts alone as meshes,
 * as Export mesh writes what is picked.
 */
class Exporting(val session: Session, val parts: Set<PartId>? = null) {
    /** The forms offered: every one for the document whole, the meshes for parts picked. */
    val forms: List<ExportForm> get() = if (parts == null) ExportForm.entries else ExportForm.MESHES
}
