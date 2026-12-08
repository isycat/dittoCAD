package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Whether this platform shows the host's keys page among the settings: the desktop's, until the web has one. */
expect val HAS_KEYS_PAGE: Boolean

/**
 * The host's keys page over [workspace]'s keys ([CadKeys]): every command with the keys that run it, its schemes, and
 * where each command's keys act, each scope a toggle (report 366). While anything on it has the keyboard, keys pressed
 * are the page's, so any keys can be recorded for a command, Ctrl+Space among them.
 */
@Composable
expect fun KeysPage(workspace: Workspace, modifier: Modifier)
