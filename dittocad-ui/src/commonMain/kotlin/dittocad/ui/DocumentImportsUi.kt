package dittocad.ui

import androidx.compose.runtime.staticCompositionLocalOf
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.importingDocument
import dittocad.model.document.importsWithin
import dittocad.model.document.makingImportsLocal
import dittocad.model.document.refreshingImports
import dittocad.model.document.relinkingImports

// Parts and assemblies imported from other files, kept linked to them (regression case 516): imported, refreshed when their
// files change, found again when moved, made parts of this document's own, and their documents opened to change them.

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

/** The parts imported from [file], which has moved to [moved], linked to it there and made again as [source], the document there, makes them. */
internal fun Session.relinkImports(file: String, moved: String, source: Document): List<String> {
    val (refreshed, gone) = document.relinkingImports(file, moved).refreshingImports(moved, source)
    changeDocument(refreshed, refreshing = true)
    return gone.map { document.part(it).name }
}

/** The file the part or the assembly picked was imported from, to open it there and change it; null where it was not. */
internal fun Session.importedFrom(): String? = when (val picked = view.selection) {
    is Selection.Part -> document.partsById[picked.id]?.from?.file
    is Selection.Assembly -> document.importsWithin(picked.id).firstNotNullOfOrNull { id -> document.part(id).from?.file }
    else -> null
}

/** The imported parts Make independent makes this document's own where [assembly] is picked: every one within it. */
internal fun Session.importsWithin(assembly: AssemblyId): List<PartId> = document.importsWithin(assembly)

/** Makes [parts], imported from other files, parts of this document's own, holding all they held. */
internal fun Session.makeImportsLocal(parts: Collection<PartId>) = changeDocument(document.makingImportsLocal(parts))

/**
 * Why [part], imported from another file, could not be refreshed, where its file is among those [unreadable] says could
 * not be read, and why: the file is found again by [request]ing it, or the part made this document's own.
 */
internal fun Session.importFailureOf(part: Part, unreadable: Map<String, String>, request: (FileRequest) -> Unit): Failure? {
    val from = part.from ?: return null
    val why = unreadable[from.file] ?: return null
    return Failure(
        "$IMPORT_NOT_REFRESHED ${from.name}",
        why,
        hint = Language.spoken.findTheFileWhereItIs(part.name),
        fixes = listOf(
            Fix(FIND_FILE) { request(FileRequest.FindImport(this, from.file)) },
            Fix(MAKE_INDEPENDENT_TITLE) { makeImportsLocal(listOf(part.id)) },
        ),
    )
}

/** Opens the document at a file's place in a tab of its own, as an imported part's mark asks. */
val LocalOpenFile = staticCompositionLocalOf<(String) -> Unit> { {} }

/** The window's files: asked for what a control needs of them, as importing or finding an imported part's file. */
val LocalPartFiles = staticCompositionLocalOf<PartFiles?> { null }

/** The tag of an imported part's title in the inspector, which opens its document. */
const val IMPORTED_FROM = "imported-from"

/** What an imported part's failure begins with, before the name of its file. */
val IMPORT_NOT_REFRESHED: String get() = Language.spoken.couldNotRefreshFrom()

/** The fix that finds an imported part's file where it is now. */
val FIND_FILE: String get() = Language.spoken.findTheFile()

/** Import from file, as the Add menu, the app menu and the palette name it. */
val IMPORT_FROM_FILE: String get() = Language.spoken.importFromFile()
