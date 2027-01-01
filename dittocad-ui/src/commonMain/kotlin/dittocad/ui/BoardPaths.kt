package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.relinkingImports
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import toolkit.files.shown

/** A board saved beside the design travels with it. Paths outside that directory keep their own root. */
internal suspend fun Document.savingBoardPaths(place: String?): Document = withContext(offWindow) {
    boardPaths(place) { folder, file ->
        val board = FilePath.of(file)
        if (board.startsWith(folder)) "./" + board.relativeTo(folder) else file
    }
}

internal suspend fun Document.openingBoardPaths(place: String?): Document = withContext(offWindow) { resolvingBoardPaths(place) }

internal fun Document.resolvingBoardPaths(place: String?): Document = boardPaths(place) { folder, file ->
    if (file.startsWith("./")) {
        val relative = FilePath.of(file.removePrefix("./"))
        if (relative.isAbsolute || relative.names.firstOrNull() == "..") throw FileFailure("Cannot resolve $file")
        folder.resolve(relative).shown
    } else {
        file
    }
}

private fun Document.boardPaths(place: String?, path: (FilePath, String) -> String): Document {
    if (place == null || isOnGitHub(place)) return this
    val folder = FilePath.of(place).parent?.takeIf { it.isAbsolute } ?: return this
    return importedFiles.fold(this) { current, file ->
        if (FileForm.of(file) != FileForm.TRACE || isOnGitHub(file)) return@fold current
        val target = path(folder, file)
        if (target == file) current else current.relinkingImports(file, target)
    }
}
