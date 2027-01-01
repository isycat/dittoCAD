package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import com.isycat.compose.ditto.StartAction
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.FileDocumentType
import com.isycat.editormodule.frame.rememberHostSearch
import com.isycat.editormodule.host.ActionBarPiece
import com.isycat.editormodule.host.EditorProgram
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostMenu
import com.isycat.editormodule.host.hostSearchables
import toolkit.appshell.PreferencesPage
import toolkit.ui.MenuItem
import toolkit.ui.SearchResult

/** What the editor beside the model contributes to the same window. */
class HostedEditor(
    val fileType: FileDocumentType,
    val newTitle: String,
    val menu: (HostDocuments, HostMenu) -> List<MenuItem>,
    val searchables: (HostDocuments) -> List<SearchResult>,
    val noticeTop: (HostDocuments) -> Dp,
    val actionBar: ActionBarPiece,
    val pages: (HostDocuments) -> List<PreferencesPage> = { emptyList() },
    val keepBars: @Composable (HostDocuments) -> Unit = {},
) {
    internal fun newAction(state: HostDocuments) = StartAction(newTitle, fileType.name, fileType.icon) { state.new(fileType) }

    internal fun newItem(state: HostDocuments) = MenuItem(newTitle, icon = fileType.icon) { state.new(fileType) }
}

internal val EditorDocument?.isCad: Boolean
    get() = this == null || this is HostedDocument || this is HostedDrawing || this is HostedReading

internal fun ActionBarPiece.withEditor(editor: HostedEditor?): ActionBarPiece =
    if (editor == null) this else ActionBarPiece(slick + editor.actionBar.slick, clicky + editor.actionBar.clicky)

/** Keep the window and its services composed while changing the look around it. */
@Composable
fun DittoOnHost(state: HostDocuments, content: @Composable () -> Unit) {
    val window = remember { movableContentOf<@Composable () -> Unit> { it() } }
    if (state.worksOn.isCad) DittoOnHost { window(content) } else window(content)
}

/** The key handler lives as long as the window. Read its active document when the person asks to search. */
@Composable
fun rememberDittoSearch(workspace: Workspace, state: HostDocuments, program: EditorProgram, opens: () -> Unit): () -> Unit {
    DisposableEffect(state.front) { onDispose { state.searchDismiss?.invoke() } }
    return rememberHostSearch(state, program) {
        if (state.front.isCad) workspace.openPalette { hostSearchables(state, program, state.documentContext::quickSearch) } else opens()
    }
}
