package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import com.isycat.editormodule.Command
import com.isycat.editormodule.Log
import com.isycat.editormodule.frame.HostScreen
import com.isycat.editormodule.frame.InWindowLayers
import com.isycat.editormodule.frame.SystemDialogs
import com.isycat.editormodule.frame.rememberHostSearch
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import com.isycat.editormodule.host.HostSettings
import com.isycat.editormodule.host.hostChord
import toolkit.appshell.keys.chordOf
import toolkit.ui.EditorTheme

/**
 * dittoCAD's window content as the editor module host draws it ([HostScreen]), for what draws it into pictures or a test
 * rather than a window: the host's tab bar and menu, its documents dittoCAD's parts and drawings ([DittoCadModule]), and
 * what both draw over it. Each key nothing in the interface took reaches the document in front, then the host, as its
 * window hands it on ([hostChord]). Open and Save As ask in dittoCAD's own picker where the workspace has one.
 */
@Composable
fun DittoScreen(workspace: Workspace) {
    val scope = rememberCoroutineScope()
    val program = remember(workspace) { dittoProgram("dittocad") { workspace } }
    val state = remember(workspace) {
        // Keyed as the workspace is: one keymap, the workspace's, made before the screen.
        val settings = HostSettings(null, Command.STANDARD, program.keyScopes, program.mainView, workspace.keymap.keymap, workspace.panels)
        val dialogs = workspace.pickerDialogs() ?: SystemDialogs
        HostDocuments(APP_NAME, HostExtensions.of(listOf(DittoCadModule(workspace))), Log(), dialogs, scope, settings = settings)
    }
    var searching by remember { mutableStateOf(false) }
    val search = rememberHostSearch(state, program) { searching = true }
    EditorTheme {
        // As the window's own hook hears them: each key pressed that nothing in the interface took.
        val unclaimed = Modifier.onKeyEvent { event ->
            state.front?.keyLeft(event) == true ||
                (
                    event.type == KeyEventType.KeyDown &&
                        chordOf(event)?.let { hostChord(state, it, interfaceHasKeys = false, search) } == true
                    )
        }
        Box(Modifier.fillMaxSize().then(unclaimed)) {
            HostScreen(state, program, controls = null, onSearch = search, searching = searching)
            InWindowLayers(state, program, searching, search) { searching = false }
        }
    }
}
