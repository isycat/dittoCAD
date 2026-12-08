package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

// The host's keys page runs on the desktop alone; the web's settings have no keys page until it runs there too.
actual val HAS_KEYS_PAGE: Boolean = false

@Composable
actual fun KeysPage(workspace: Workspace, modifier: Modifier) = Unit
