package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import toolkit.appshell.keys.KeySection
import toolkit.appshell.keys.KeyboardPage

actual val HAS_KEYS_PAGE: Boolean = true

@Composable
actual fun KeysPage(workspace: Workspace, modifier: Modifier) = KeyboardPage(
    workspace.keymap.keymap,
    modifier.onFocusChanged { workspace.recordingKeys = it.hasFocus },
    sections = listOf(KeySection(CadKeys.CONTEXT.title, workspace.keymap.declarations)),
)
