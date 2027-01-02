package dittocad.ui

import dittocad.model.document.BoardLink
import dittocad.model.document.BoardSource
import dittocad.model.document.Document
import dittocad.model.document.hasBoardFrom
import dittocad.model.document.importingBoard
import dittocad.model.document.linkedBoards
import dittocad.model.document.refreshingBoard
import dittocad.model.document.relinkingImports
import kotlinx.coroutines.withContext

internal fun DocumentFiles.opensDropped(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in FileForm.OPENED || (boards != null && FileForm.of(name) == FileForm.TRACE)

/** An empty selection asks for the project's only board. */
fun interface BoardReader {
    fun read(bytes: ByteArray, selection: List<BoardLink>): List<BoardSource>

    fun snapshotAt(place: String?, bytes: ByteArray, selection: List<BoardLink>): BoardSnapshot = BoardSnapshot(read(bytes, selection))

    fun readAt(place: String?, bytes: ByteArray, selection: List<BoardLink>): List<BoardSource> =
        snapshotAt(place, bytes, selection).complete()
}

data class AbsentBoards(val project: String, val links: Set<BoardLink>)

class BoardSnapshot(val sources: List<BoardSource>, val absent: AbsentBoards? = null) {
    fun complete(): List<BoardSource> {
        require(absent == null) { "A selected board is missing from ${absent?.project}" }
        return sources
    }

    internal fun matches(selection: List<BoardLink>): Boolean {
        if (selection.isEmpty()) return absent == null && sources.size == 1
        val missing = absent?.links.orEmpty()
        val available = sources.map { BoardLink(it.board, it.variant) }
        return selection.toSet().containsAll(missing) && available == selection.filterNot(missing::contains)
    }
}

internal suspend fun DocumentFiles.readBoards(file: OpenedFile, selection: List<BoardLink>): List<BoardSource> =
    boardSnapshot(file, selection, partial = false).sources

private suspend fun DocumentFiles.boardSnapshot(file: OpenedFile, selection: List<BoardLink>, partial: Boolean): BoardSnapshot {
    val reader = boards ?: throw FileFailure("Cannot read ${file.fileName} here")
    return withContext(offWindow) {
        try {
            val bytes = requireNotNull(file.bytes?.takeIf { file.form == FileForm.TRACE }) { "Expected a dittoTRACE project" }
            val result = reader.snapshotAt(file.place, bytes, selection)
            if (!partial) result.complete()
            require(result.matches(selection)) { "The boards in the project have changed" }
            result
        } catch (failed: IllegalArgumentException) {
            throw FileFailure("${file.fileName}: ${failed.message}", failed)
        }
    }
}

internal suspend fun Session.importBoard(file: String, source: BoardSource) {
    val before = document
    val (imported, assembly) = withContext(offWindow) { before.importingBoard(file, source.document.part(source.anchor).name, source) }
    requireCurrent(before, file)
    changeDocument(imported)
    if (document != imported) return
    view.enterPart(null)
    view.select(Selection.Assembly(assembly))
}

internal suspend fun Session.refreshBoards(files: DocumentFiles, file: String, place: String, picked: OpenedFile) {
    val selection = document.linkedBoards(file)
    if (selection.isEmpty()) throw FileFailure("$file is not linked to a board")
    val snapshot = files.boardSnapshot(picked, selection, partial = file == place)
    // File requests are serial, but the person can edit the design while the board is read.
    val before = document
    val currentBoards = before.linkedBoards(file)
    if (currentBoards.isEmpty()) return
    if (currentBoards != selection) throw FileFailure("The document changed while reading $file")
    val refreshed = withContext(offWindow) {
        val updated = snapshot.sources.fold(before) { current, board -> current.refreshingBoard(file, board).first }
        if (file == place) updated else updated.relinkingImports(file, place)
    }
    requireCurrent(before, file)
    if (refreshed !== before) changeDocument(refreshed, refreshing = true)
    val retained = (absentBoards - file - place).filterKeys { document.hasBoardFrom(it) }
    absentBoards = snapshot.absent?.let { retained + (place to it) } ?: retained
}

private fun Session.requireCurrent(before: Document, file: String) {
    if (document !== before) throw FileFailure("The document changed while reading $file")
}
