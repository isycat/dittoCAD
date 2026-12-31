package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import com.isycat.editormodule.Command
import com.isycat.editormodule.Log
import com.isycat.editormodule.frame.EditorWindow
import com.isycat.editormodule.frame.WindowDialogs
import com.isycat.editormodule.frame.rememberHostSearch
import com.isycat.editormodule.host.DesktopHost
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import com.isycat.editormodule.host.HostSettings
import com.isycat.editormodule.host.InputRouter
import kotlinx.coroutines.Dispatchers
import toolkit.bugs.BugFiling
import toolkit.ui.BugReportLayer
import toolkit.ui.BugReporter
import toolkit.ui.EditorTheme
import toolkit.ui.LocalBugReporter
import toolkit.ui.TextFocus

/**
 * dittoCAD's window content as the editor module host draws it ([EditorWindow]), for what draws it into pictures or a
 * test rather than a window: the host's tab bar and menu, its documents dittoCAD's parts and drawings ([DittoCadModule]),
 * and what both draw over it, its keys routed as the window routes them ([InputRouter]). Open and Save As ask in
 * dittoCAD's own picker where the workspace has one. The host reads and writes files one at a time on Java's IO threads,
 * as the desktop's host does, each counted as work off the window's thread ([OffWindow]), so what waits for the window
 * to settle waits for a save the host began, as for one of dittoCAD's own. Its About shows [licences], where given. The app's
 * [icon] is the platform's to bring: here it is blank unless one is given.
 */
@Composable
fun DittoScreen(workspace: Workspace, licences: (suspend () -> String)? = null, icon: @Composable () -> Painter = NO_ICON) {
    val scope = rememberCoroutineScope()
    val program = remember(workspace) { dittoProgram("dittocad", icon, licences) { workspace } }
    val state = remember(workspace) {
        // Keyed as the workspace is: one keymap, the workspace's, made before the screen.
        val settings =
            HostSettings(
                null,
                Command.STANDARD,
                program.keyScopes,
                program.mainView,
                madeKeymap = workspace.keymap.keymap,
            )
        val dialogs = workspace.fileDialogs ?: WindowDialogs
        HostDocuments(
            APP_NAME,
            HostExtensions.of(listOf(DittoCadModule(workspace), CadGitModule(workspace))),
            Log(),
            dialogs,
            scope,
            settings = settings,
            newMakesDocument = program.newMakesDocument,
            platform = DesktopHost(OffWindow.counted(Dispatchers.IO.limitedParallelism(1))),
        )
    }
    var searching by remember { mutableStateOf(false) }
    val search = rememberHostSearch(state, program) { searching = true }
    val keys = remember(state) { InputRouter(state, TextFocus(), search) }
    // The feedback card, as the window has it: its picture the one the workspace takes.
    val card = remember(workspace) {
        workspace.reporting?.kept?.let { reports ->
            BugReporter(scope, { reports.pixels().asSkiaBitmap().makeClone() }, { checkNotNull(BugFiling.filer) }, { BugFiling.source })
        }
    }
    // The host's theme gives the base; dittoCAD's look goes on top of it, as in its window.
    EditorTheme {
        DittoOnHost {
            FeedbackRowReports(workspace, state)
            CompositionLocalProvider(LocalBugReporter provides card) {
                EditorWindow(
                    state,
                    program,
                    remember(workspace) { DittoWindows(workspace) },
                    keys,
                    composeKeys = true,
                    search = search,
                    searching = searching,
                    onSearched = { searching = false },
                    onPreviewKey = { card?.holds(it) == true || (card?.takesKeys != true && workspace.reportKey(it)) },
                )
            }
            card?.let { BugReportLayer(it) }
        }
    }
}

/** An icon that draws nothing, for a window nobody looks at the icon of. */
internal val NO_ICON: @Composable () -> Painter = { ColorPainter(Color.Transparent) }
