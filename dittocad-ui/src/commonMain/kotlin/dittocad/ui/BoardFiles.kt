package dittocad.ui

import dittocad.model.document.BoardLink
import dittocad.model.document.BoardSource
import dittocad.model.document.Document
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

    fun readAt(place: String?, bytes: ByteArray, selection: List<BoardLink>): List<BoardSource> = read(bytes, selection)
}

internal suspend fun DocumentFiles.readBoards(file: OpenedFile, selection: List<BoardLink>): List<BoardSource> {
    val reader = boards ?: throw FileFailure("Cannot read ${file.fileName} here")
    return withContext(offWindow) {
        try {
            val bytes = requireNotNull(file.bytes?.takeIf { file.form == FileForm.TRACE }) { "Expected a dittoTRACE project" }
            val result = reader.readAt(file.place, bytes, selection)
            val keys = result.map { BoardLink(it.board, it.variant) }
            require(if (selection.isEmpty()) keys.size == 1 else keys == selection) { "The boards in the project have changed" }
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
    val sources = files.readBoards(picked, selection)
    // File requests are serial, but the person can edit the design while the board is read.
    val before = document
    val currentBoards = before.linkedBoards(file)
    if (currentBoards.isEmpty()) return
    if (currentBoards != selection) throw FileFailure("The document changed while reading $file")
    val refreshed = withContext(offWindow) {
        val updated = sources.fold(before) { current, board -> current.refreshingBoard(file, board).first }
        if (file == place) updated else updated.relinkingImports(file, place)
    }
    requireCurrent(before, file)
    changeDocument(refreshed, refreshing = true)
}

private fun Session.requireCurrent(before: Document, file: String) {
    if (document !== before) throw FileFailure("The document changed while reading $file")
}
