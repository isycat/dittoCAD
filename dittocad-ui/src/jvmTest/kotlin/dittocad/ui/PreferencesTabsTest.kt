package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * dittoCAD's pages of the host's Preferences: General, Quicklists and Quick actions, before the host's Keyboard page,
 * each named whole on its tab, never clipped or cut short, at the width Preferences opens at.
 */
@OptIn(ExperimentalTestApi::class)
class PreferencesTabsTest {
    @Test
    fun thePagesAreGeneralQuicklistsAndQuickActions() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        assertEquals(listOf("General", "Quicklists", "Quick actions"), dittoPreferencesPages(workspace).map { it.title })
        assertEquals(listOf("general", "quicklists", "quick-actions"), dittoPreferencesPages(workspace).map { it.id })
    }

    @Test
    fun aSharedGeneralPageLeavesTheDesignSettingsOnTheirOwnTab() {
        val workspace = Workspace()
        val general = dittoPreferencesPages(workspace).first()
        val pages = dittoPreferencesPages(workspace, listOf(general))
        assertEquals(listOf("general", "dittocad", "quicklists", "quick-actions"), pages.map { it.id })
        assertEquals(general, pages.first())
    }

    @Test
    fun noPagesTitleIsClippedOrCutShort() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { Column(Modifier.width(PREFERENCES_WIDTH)) { PreferencesPages(workspace) } }
        waitForIdle()
        SettingsPages.entries.forEach { section ->
            val node = onAllNodes(
                SemanticsMatcher("the tab's title ${section.title}") {
                    it.config.getOrNull(SemanticsProperties.Text)?.joinToString() == section.title
                },
                useUnmergedTree = true,
            ).fetchSemanticsNodes().first()
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val layout = layouts.single()
            (0 until layout.lineCount).forEach { line ->
                assertTrue(!layout.isLineEllipsized(line), "${section.title} is cut short")
                assertTrue(layout.getLineRight(line) <= layout.size.width + 1, "${section.title} runs past its room")
                assertTrue(layout.getLineBottom(line) <= layout.size.height + 1, "${section.title} is clipped below")
            }
        }
    }

    private companion object {
        /** How wide Preferences opens. */
        val PREFERENCES_WIDTH = 820.dp
    }
}
