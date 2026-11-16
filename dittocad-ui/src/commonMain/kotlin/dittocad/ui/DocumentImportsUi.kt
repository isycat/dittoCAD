package dittocad.ui

import androidx.compose.runtime.staticCompositionLocalOf
import dittocad.model.document.Document
import dittocad.model.document.importingDocument
import dittocad.model.document.refreshingImports

// Parts and assemblies imported from other documents, kept linked to them (owner report 516): imported, refreshed from
// afar, and their documents opened to change them.

/** [source], the document at [file] named [name], imported: its one part as a part, or its parts as an assembly of them, selected. */
internal fun Session.importDocument(file: String, name: String, source: Document) {
    val (imported, assembly) = document.importingDocument(file, name, source)
    changeDocument(imported)
    if (document != imported) return
    view.enterPart(null)
    view.select(assembly?.let(Selection::Assembly) ?: Selection.Part(imported.parts.last().id))
}

/** The files the document's imported parts came from, each once. */
internal fun Session.importedFiles(): List<String> = document.parts.mapNotNull { it.from?.file }.distinct()

/** The parts imported from [file] made again as [source], the document now there, makes them; the names of those it no longer holds. */
internal fun Session.refreshImportsFrom(file: String, source: Document): List<String> {
    val (refreshed, gone) = document.refreshingImports(file, source)
    changeDocument(refreshed, refreshing = true)
    return gone.map { document.part(it).name }
}

/** The file the part or the assembly picked was imported from, to open it there and change it; null where it was not. */
internal fun Session.importedFrom(): String? = when (val picked = view.selection) {
    is Selection.Part -> document.parts.firstOrNull { it.id == picked.id }?.from?.file
    is Selection.Assembly -> document.parts.firstOrNull { it.assembly == picked.id }?.from?.file
    else -> null
}

/** Opens the document at a file's place in a tab of its own, as an imported part's mark asks. */
val LocalOpenFile = staticCompositionLocalOf<(String) -> Unit> { {} }

/** The tag of an imported part's title in the inspector, which opens its document. */
const val IMPORTED_FROM = "imported-from"
