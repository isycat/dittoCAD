package dittocad.ui

import dittocad.model.document.BoardLink
import dittocad.model.document.BoardSource
import dittocad.model.document.Document
import dittocad.model.document.boardAnchor
import dittocad.model.document.hasBoardFrom
import dittocad.model.document.importingBoard
import dittocad.model.document.linkedBoards
import dittocad.model.document.refreshingBoard
import dittocad.model.document.relinkingImports
import dittocad.model.document.switchingBoard
import kotlinx.coroutines.withContext

internal fun DocumentFiles.opensDropped(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in FileForm.OPENED || (boards != null && FileForm.of(name) == FileForm.TRACE)

/** An empty selection asks for the project's only board. */
fun interface BoardReader {
    fun read(bytes: ByteArray, selection: List<BoardLink>): List<BoardSource>

    fun projectAt(place: String?, bytes: ByteArray): BoardProject? = null

    fun snapshotAt(place: String?, bytes: ByteArray, selection: List<BoardLink>): BoardSnapshot = BoardSnapshot(read(bytes, selection))

    fun readAt(place: String?, bytes: ByteArray, selection: List<BoardLink>): List<BoardSource> =
        snapshotAt(place, bytes, selection).complete()
}

data class AbsentBoards(val project: String, val links: Set<BoardLink>)

data class BoardChoice(val link: BoardLink, val name: String)

class BoardProject(val choices: List<BoardChoice>, val read: (List<BoardLink>) -> BoardSnapshot)

class BoardSnapshot(
    val sources: List<BoardSource>,
    val absent: AbsentBoards? = null,
    val choices: List<BoardChoice> = emptyList(),
) {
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

internal suspend fun <T> DocumentFiles.readBoardFile(file: OpenedFile, read: (BoardReader, ByteArray) -> T): T {
    val reader = boards ?: throw FileFailure("Cannot read ${file.fileName} here")
    return withContext(offWindow) {
        try {
            val bytes = requireNotNull(file.bytes?.takeIf { file.form == FileForm.TRACE }) { "Expected a dittoTRACE project" }
            read(reader, bytes)
        } catch (failed: IllegalArgumentException) {
            throw FileFailure("${file.fileName}: ${failed.message}", failed)
        }
    }
}

internal suspend fun DocumentFiles.boardSnapshot(file: OpenedFile, selection: List<BoardLink>, partial: Boolean): BoardSnapshot =
    readBoardFile(file) { reader, bytes -> reader.snapshotAt(file.place, bytes, selection).checked(selection, partial) }

internal fun BoardSnapshot.checked(selection: List<BoardLink>, partial: Boolean): BoardSnapshot {
    if (!partial) complete()
    require(matches(selection)) { "The boards in the project have changed" }
    return this
}

internal suspend fun Session.importBoard(file: String, source: BoardSource, choices: List<BoardChoice> = emptyList()) {
    val before = document
    val (imported, assembly) = withContext(offWindow) { before.importingBoard(file, source.document.part(source.anchor).name, source) }
    requireCurrent(before, file)
    changeDocument(imported)
    if (document != imported) return
    rememberChoices(file, choices)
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
    rememberChoices(place, snapshot.choices)
    val retained = (absentBoards - file - place).filterKeys { document.hasBoardFrom(it) }
    absentBoards = snapshot.absent?.let { retained + (place to it) } ?: retained
}

private fun Session.rememberChoices(place: String, choices: List<BoardChoice>) {
    if (boardChoices[place] == choices) return
    val retained = boardChoices.filterKeys { document.hasBoardFrom(it) }
    boardChoices = retained + (place to choices)
}

internal suspend fun FileRequest.SwitchBoard.applyTo(files: DocumentFiles) {
    val placed = files as? PlacedFiles ?: throw FileFailure("The board project cannot be read here")
    val before = session.document
    val file = before.boardAnchor(assembly)?.from?.file ?: return
    val snapshot = files.boardSnapshot(placed.read(file), listOf(board), partial = false)
    val next = withContext(offWindow) { before.switchingBoard(assembly, snapshot.sources.single()) }
    session.requireCurrent(before, file)
    session.changeDocument(next, refreshing = true)
    session.rememberChoices(file, snapshot.choices)
}

private fun Session.requireCurrent(before: Document, file: String) {
    if (document !== before) throw FileFailure("The document changed while reading $file")
}
