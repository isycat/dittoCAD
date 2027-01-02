package dittocad.ui

import androidx.compose.runtime.staticCompositionLocalOf
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentLink
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.boardAnchor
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
internal fun Session.importedFiles(): List<String> = document.importedFiles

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
internal fun Session.importedFrom(): DocumentLink? = when (val picked = view.selection) {
    is Selection.Part -> document.partsById[picked.id]?.from
    is Selection.Assembly -> importsToDetach(picked.id).firstNotNullOfOrNull { id -> document.part(id).from }
    else -> null
}

internal fun DocumentLink.openSource() = FileRequest.OpenAt(file, board?.copy(component = null))

internal fun DocumentLink.openFromMark(files: PartFiles?, openFile: (String) -> Unit) {
    if (files != null && board != null) files.request(openSource()) else openFile(file)
}

/** Detaching the board's anchor detaches all its components with it. */
internal fun Session.importsToDetach(assembly: AssemblyId): List<PartId> =
    document.boardAnchor(assembly)?.let { listOf(it.id) } ?: document.importsWithin(assembly)

/** Makes [parts], imported from other files, parts of this document's own, holding all they held. */
internal fun Session.makeImportsLocal(parts: Collection<PartId>) = changeDocument(document.makingImportsLocal(parts))

/**
 * Why [part], imported from another file, could not be refreshed, where its file is among those [unreadable] says could
 * not be read, and why: the file is found again by [request]ing it, or the part made this document's own.
 */
internal fun Session.importFailureOf(part: Part, unreadable: Map<String, String>, request: (FileRequest) -> Unit): Failure? {
    val anchor = part.assembly?.takeIf { part.from?.board != null }?.let(document::boardAnchor) ?: part
    val from = anchor.from ?: return null
    val why = unreadable[from.file]
    val missing = absentBoards[from.file]?.takeIf { from.board in it.links }
    if (why == null && missing == null) return null
    val independent = Fix(MAKE_INDEPENDENT_TITLE) { makeImportsLocal(listOf(anchor.id)) }
    return if (why != null) {
        val project = if (from.board == null) from.name else boardProjectTitle(from.file)
        Failure(
            "$IMPORT_NOT_REFRESHED $project",
            why.ifEmpty { null },
            hint = Language.spoken.findTheFileWhereItIs(if (from.board == null) part.name else project),
            fixes = listOf(Fix(FIND_FILE) { request(FileRequest.FindImport(this, from.file)) }, independent),
        )
    } else {
        val project = requireNotNull(missing).project
        Failure(
            Language.spoken.boardNoLongerIn(from.name, project),
            null,
            hint = Language.spoken.pickAnotherBoardOrMakeIndependent(project),
            fixes = listOf(independent),
        )
    }
}

internal fun boardProjectTitle(place: String): String {
    val path = place.replace('\\', '/')
    val parent = path.substringBeforeLast('/', "")
    return if (parent.isNotEmpty() && path.substringAfterLast('/') == "project.${FileForm.TRACE.extension}") {
        parent.substringAfterLast('/')
    } else {
        projectTitleOf(place)
    }
}

/** Opens the document at a file's place in a tab of its own, as an imported part's mark asks. */
val LocalOpenFile = staticCompositionLocalOf<(String) -> Unit> { {} }

/** The window's files: asked for what a control needs of them, as importing or finding an imported part's file. */
val LocalPartFiles = staticCompositionLocalOf<PartFiles?> { null }

/** What an imported part's failure begins with, before the name of its file. */
val IMPORT_NOT_REFRESHED: String get() = Language.spoken.couldNotRefreshFrom()

/** The fix that finds an imported part's file where it is now. */
val FIND_FILE: String get() = Language.spoken.findTheFile()

/** Import from file, as the Add menu, the app menu and the palette name it. */
val IMPORT_FROM_FILE: String get() = Language.spoken.importFromFile()
