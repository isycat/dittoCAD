package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import dittocad.revision.BUILD_LABEL
import dittocad.revision.BUILD_REVISION
import dittocad.revision.BUILD_VERSION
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
        if (BUILD_REVISION.isNotEmpty()) assertEquals(1, onAllNodesWithText(BUILD_REVISION).fetchSemanticsNodes().size)
    }

    @Test
    fun theRevisionIsTheCommitsHashAndTimeWhereGitIsThere() {
        val label = Regex("[0-9a-f]{8}\\+? · \\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d UTC")
        assertTrue(BUILD_REVISION.isEmpty() || label.matches(BUILD_REVISION), BUILD_REVISION)
    }

    @Test
    fun aBuildThatIsNoReleaseShowsTheNextReleaseAsADevelopmentBuildWithItsCommit() {
        assertEquals("", BUILD_VERSION)
        val label = Regex("\\d+\\.\\d+\\.\\d+-dev( · .+)?")
        assertTrue(label.matches(BUILD_LABEL), BUILD_LABEL)
        assertTrue(BUILD_REVISION.isEmpty() || BUILD_LABEL.endsWith(" · $BUILD_REVISION"), BUILD_LABEL)
    }
}
