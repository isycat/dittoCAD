package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import toolkit.appshell.PreferencesContent
import toolkit.appshell.preferencesPageNamed
import toolkit.ui.EditorTheme

/** dittoCAD's pages of the host's Preferences as the host shows them, at the one [first] names, for a test to look through. */
@Composable
internal fun PreferencesPages(workspace: Workspace, modifier: Modifier = Modifier, first: String? = null) {
    val pages = remember(workspace) { dittoPreferencesPages(workspace) }
    var shown by remember { mutableStateOf(preferencesPageNamed(pages, first)) }
    EditorTheme { DittoOnHost { PreferencesContent(pages, shown, modifier) { shown = it } } }
}
