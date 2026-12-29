package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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

/** The host's one search over every page of Preferences, at the top of their list. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.settingsSearch(): SemanticsNodeInteraction = onNodeWithContentDescription("Search settings")

/** Chooses the one called [name] of a setting's few, tagged [setting]. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.chosenIn(setting: String, name: String) {
    onNodeWithTag(setting).performScrollTo()
    onNode(hasText(name) and hasAnyAncestor(hasTestTag(setting)), useUnmergedTree = true).performClick()
}
