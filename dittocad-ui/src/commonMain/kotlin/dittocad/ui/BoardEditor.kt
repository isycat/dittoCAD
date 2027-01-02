package dittocad.ui

import androidx.compose.runtime.snapshotFlow
import com.isycat.editormodule.extension.EditorDocument
import kotlinx.coroutines.flow.first
import toolkit.files.FilePath

fun interface BoardEditor {
    fun showBoard(document: EditorDocument, board: String): Boolean
}

internal suspend fun Workspace.openBoard(file: FilePath, board: String) {
    val window = sharedDocuments() ?: throw FileFailure(Language.spoken.cannotShowBoard(board))
    window.open(file)
    snapshotFlow { file in window.opening }.first { !it }
    // The host gives a directory project its directory as the tab's file.
    val shown = window.front?.takeIf { !it.untitled && (it.file == file || it.file == file.parent) }
    if (window.problem == null && (shown == null || (documentFiles as? BoardEditor)?.showBoard(shown, board) != true)) {
        window.problem = Language.spoken.cannotShowBoard(board)
    }
}
