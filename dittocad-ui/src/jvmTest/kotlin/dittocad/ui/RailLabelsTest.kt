package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The settings' rail (docs/ux-standards.md, "A rail title is whole and the rail is even"): its titles are General,
 * Shortcuts, Quicklists and Quick actions; each is shown whole, wrapping between words onto a second line where one is
 * too narrow, never clipped; and every entry is the same height.
 */
@OptIn(ExperimentalTestApi::class)
class RailLabelsTest {
    @Test
    fun theRailNamesTheSettingsPages() {
        assertEquals(listOf("General", "Shortcuts", "Quicklists", "Quick actions"), SettingsSection.entries.map { it.title })
    }

    @Test
    fun noRailTitleIsClippedAndAWideOneWrapsBetweenWords() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoTheme { Column(Modifier.width(900.dp)) { SettingsPage(workspace) } } }
        waitForIdle()
        SettingsSection.entries.forEach { section ->
            val node = onAllNodes(
                SemanticsMatcher("the rail's title ${section.title}") {
                    it.config.getOrNull(SemanticsProperties.Text)?.joinToString() == section.title
                } and hasAnyAncestor(tab),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().first() // a selected title's glow is a second copy of it
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val layout = layouts.single()
            assertTrue(!layout.hasVisualOverflow, "${section.title} is clipped")
            (0 until layout.lineCount).forEach { line ->
                assertTrue(!layout.isLineEllipsized(line), "${section.title} is cut short")
                assertTrue(layout.getLineRight(line) <= layout.size.width + 1, "${section.title} runs past its room")
                val end = layout.getLineEnd(line)
                assertTrue(end == section.title.length || section.title[end - 1] == ' ', "${section.title} breaks inside a word")
            }
        }
    }

    @Test
    fun everyRailEntryIsTheSameHeight() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoTheme { Column(Modifier.width(900.dp)) { SettingsPage(workspace) } } }
        waitForIdle()
        val heights = onAllNodes(tab).fetchSemanticsNodes().map { it.boundsInRoot.height }
        assertEquals(SettingsSection.entries.size, heights.size, "a rail entry for each page")
        assertEquals(1, heights.distinct().size, "rail entries' heights: $heights")
    }

    private val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
}
