package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.Action
import com.isycat.compose.ditto.ActionRow
import com.isycat.compose.ditto.IconButton
import dittocad.model.document.AssemblyId
import dittocad.model.document.DocumentLink
import dittocad.model.document.Part

@Composable
internal fun BoardMark(from: DocumentLink) {
    val files = LocalPartFiles.current
    val openFile = LocalOpenFile.current
    IconButton(
        Icons.AutoMirrored.Outlined.OpenInNew,
        importCaption(from.name),
        { from.openFromMark(files, openFile) },
        modifier = Modifier.testTag(IMPORT_MARK),
    )
}

@Composable
internal fun BoardRows(session: Session, assembly: AssemblyId, anchor: Part) {
    val from = requireNotNull(anchor.from)
    val files = LocalPartFiles.current
    val unreadable = files?.unreadable.orEmpty()
    val problem = session.importFailureOf(anchor, unreadable) { files?.request(it) }
    if (problem != null) {
        FailureCard(problem, inline = true)
    } else {
        val reimport = Action(Language.spoken.reimport(), Icons.Outlined.Refresh, enabled = files != null) {
            files?.request(FileRequest.RefreshImports(session, from.file, asked = true))
        }
        ActionRow(listOf(reimport, independentAction(session)))
    }
    if (from.file !in unreadable) {
        val current = BoardChoice(requireNotNull(from.board), from.name)
        val choices = session.boardChoices[from.file].orEmpty()
        ListChoice(Language.spoken.boardLabel(), choices, current, BoardChoice::name, placeholder = from.name) { chosen ->
            if (chosen.link != current.link) files?.request(FileRequest.SwitchBoard(session, assembly, chosen.link))
        }
    }
}
