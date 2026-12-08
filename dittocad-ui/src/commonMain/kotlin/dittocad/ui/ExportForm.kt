package dittocad.ui

import dittocad.model.document.PartId
import dittocad.model.exchange.MeshForm

/** What a part can be exported as, each a form of file other programs read, with what it holds, and its mesh form where it is a mesh. */
enum class ExportForm(val form: FileForm, val title: String, private val holdsSaid: () -> String, val mesh: MeshForm? = null) {
    STEP(FileForm.STEP, "STEP", { Language.spoken.exactSolidsWithTheirFacesNames() }),
    STL(FileForm.STL, "STL", { Language.spoken.aMeshOfEveryVolumeFor() }, MeshForm.STL),
    THREE_MF(FileForm.THREE_MF, "3MF", { Language.spoken.aMeshOfEveryVolumeEach() }, MeshForm.THREE_MF),
    OBJ(FileForm.OBJ, "OBJ", { Language.spoken.aMeshOfEveryVolumeEach2() }, MeshForm.OBJ),
    DXF(FileForm.DXF, "DXF", { Language.spoken.theCurvesOfASketchFor() }),
    ;

    /** The words, in the language spoken now. */
    val holds: String get() = holdsSaid()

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
