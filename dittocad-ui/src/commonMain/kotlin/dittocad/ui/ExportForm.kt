package dittocad.ui

/** What a part can be exported as, each a form of file other programs read, with what it holds. */
enum class ExportForm(val form: FileForm, val title: String, val holds: String) {
    STEP(FileForm.STEP, "STEP", "Exact solids with their faces' names and colours, for any CAD system"),
    STL(FileForm.STL, "STL", "A mesh of every volume, for printing"),
    THREE_MF(FileForm.THREE_MF, "3MF", "A mesh of every volume with its units, for printing"),
    DXF(FileForm.DXF, "DXF", "The curves of a sketch, for drawing and cutting programs"),
}
