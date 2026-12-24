package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import dittocad.revision.BUILD_REVISION
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The revision the build is made from, at the foot of the start page. */
@OptIn(ExperimentalTestApi::class)
class BuildRevisionTest {
    @Test
    fun theStartPageShowsTheRevisionThisBuildIsMadeFrom() = uiTestV1 {
        val workspace = Workspace()
        setContent { DittoScreen(workspace) }
        val shown = onAllNodesWithTag(BUILD_REVISION_TAG).fetchSemanticsNodes().size
        assertEquals(if (BUILD_REVISION.isEmpty()) 0 else 1, shown)
    }

    @Test
    fun theRevisionIsTheCommitsHashAndTimeWhereGitIsThere() {
        val label = Regex("[0-9a-f]{8}\\+? · \\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d UTC")
        assertTrue(BUILD_REVISION.isEmpty() || label.matches(BUILD_REVISION), BUILD_REVISION)
    }
}
