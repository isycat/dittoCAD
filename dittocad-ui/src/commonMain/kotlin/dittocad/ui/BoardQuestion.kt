package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.DittoSized
import com.isycat.compose.ditto.DittoSizes
import com.isycat.compose.ditto.Option
import com.isycat.compose.ditto.PathField
import com.isycat.compose.ditto.PropertyRow
import com.isycat.compose.ditto.SelectField
import dittocad.model.document.BoardLink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

internal class ChosenBoard(val file: OpenedFile, val snapshot: BoardSnapshot)

internal class BoardFile(val file: OpenedFile, val project: BoardProject) {
    val path = file.place ?: file.fileName
    val options = project.choices.map { Option(it.link, it.name) }
}

internal class BoardQuestion(private val files: DocumentFiles, val initial: BoardFile) {
    val answer = CompletableDeferred<Pair<BoardFile, BoardLink>?>()

    suspend fun browse(): OpenedFile? = files.pickBoardProject()

    suspend fun project(path: String, picked: OpenedFile?): BoardFile {
        val file = picked ?: (files as? PlacedFiles)?.read(path) ?: throw FileFailure(Language.spoken.pickerNotThereAnyMore(path))
        return files.boardFile(file) ?: throw FileFailure(Language.spoken.noBoards())
    }
}

private suspend fun DocumentFiles.boardFile(file: OpenedFile): BoardFile? =
    readBoardFile(file) { reader, bytes -> reader.projectAt(file.place, bytes)?.let { BoardFile(file, it) } }

internal suspend fun Workspace.chooseBoard(files: DocumentFiles, file: OpenedFile, link: BoardLink?): ChosenBoard? {
    val initial = if (link == null) files.boardFile(file) else null
    if (initial == null) return ChosenBoard(file, files.boardSnapshot(file, listOfNotNull(link), partial = false))
    val question = BoardQuestion(files, initial)
    boardQuestion = question
    val (picked, board) = try {
        question.answer.await()
    } finally {
        boardQuestion = null
    } ?: return null
    val selection = listOf(board)
    val snapshot = files.readBoardFile(picked.file) { _, _ ->
        picked.project.read(selection).checked(selection, partial = false)
    }
    return ChosenBoard(picked.file, snapshot)
}

private class ProjectPath(val path: String, val file: OpenedFile? = null)

@Composable
internal fun BoardQuestionDialog(question: BoardQuestion) {
    val initial = remember(question) { ProjectPath(question.initial.path, question.initial.file) }
    var path by remember(question) { mutableStateOf(initial) }
    var project by remember(path) { mutableStateOf(question.initial.takeIf { path === initial }) }
    var failure by remember(path) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(path) {
        if (project == null && FileForm.of(path.path) == FileForm.TRACE) {
            try {
                project = question.project(path.path, path.file)
            } catch (failed: FileFailure) {
                failure = failed.message
            }
        }
    }
    val picked = project
    val options = picked?.options.orEmpty()
    var board by remember(picked) { mutableStateOf(picked?.project?.choices?.firstOrNull()?.link) }
    val browse: () -> Unit = {
        scope.launch {
            try {
                question.browse()?.let { path = ProjectPath(it.place ?: it.fileName, it) }
            } catch (failed: FileFailure) {
                failure = failed.message
            }
        }
    }
    AnswerDialog(
        Language.spoken.importBoard(),
        { question.answer.complete(null) },
        Language.spoken.import(),
        { if (picked != null) board?.let { question.answer.complete(picked to it) } },
        enabled = picked != null && board != null,
    ) {
        PropertyRow(Language.spoken.projectLabel()) {
            DittoSized(DittoSizes.Standard) {
                PathField(
                    path.path,
                    { path = ProjectPath(it) },
                    browse,
                    Language.spoken.projectLabel(),
                    Modifier.weight(1f).typingField { it.hasFocus }.testTag("board-project"),
                )
            }
        }
        PropertyRow(Language.spoken.boardLabel()) {
            DittoSized(DittoSizes.Standard) {
                SelectField(
                    options,
                    board,
                    { board = it },
                    Language.spoken.boardLabel(),
                    Modifier.weight(1f).testTag("board-choice"),
                )
            }
        }
        if (picked != null && options.isEmpty()) Asked(Language.spoken.noBoards())
        failure?.let { Asked(it) }
    }
}
