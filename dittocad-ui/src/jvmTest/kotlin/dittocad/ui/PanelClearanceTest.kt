package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.unit.dp
import dittocad.model.document.FeatureId
import dittocad.viewport.Annotation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Sizes written on the model keep clear of the panels, the view cube and the action bar standing over it. */
@OptIn(ExperimentalTestApi::class)
class PanelClearanceTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)

    private fun ComposeUiTest.boundsTagged(prefix: String): List<Rect> = onAllNodes(
        SemanticsMatcher("tagged $prefix") {
            it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith(prefix) ==
                true
        },
    )
        .fetchSemanticsNodes().map { it.boundsInRoot }

    @Test
    fun aSizeMovesSidewaysWhenAPanelCoversTheWholeHeight() = uiTest {
        val camera = sample.view.camera
        val size = DrivenSize("width", "10 mm", Annotation.Note(camera.target, "10", fixed = true))
        val panel = Rect(0f, 0f, 200f, 300f)
        val covered = listOf(panel, Rect(0f, -300f, 400f, 0f), Rect(0f, 300f, 400f, 600f))
        setContent {
            DittoTheme {
                Box(Modifier.size(400.dp, 300.dp)) {
                    Dimensions(emptyList(), camera, 400, 300, driven = listOf(size), covered = covered)
                }
            }
        }
        waitForIdle()
        val label = boundsTagged("$DRIVEN_SIZE:").single()
        assertTrue(!label.isEmpty && label.left >= panel.right && label.right <= 400f, "visible beside the panel: $label")
    }

    @Test
    fun aSizeNeverStandsUnderAPanel() = uiTest {
        sample.view.select(Selection.Feature(FeatureId("F1")))
        val workspace = Workspace(sample)
        setContent { DittoScreen(workspace) }
        val framed = sample.view.camera
        // Nearer and nearer, the plate's sizes reach out under the panels at the viewport's sides.
        val under = ZOOMS.map { zoom ->
            sample.view.camera = framed.copy(distance = framed.distance * zoom)
            waitForIdle()
            val panels =
                Panel.entries.mapNotNull(workspace.panels::bounds) +
                    onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(SELECTION_ACTIONS))).fetchSemanticsNodes().map {
                        it.boundsInRoot
                    }
            assertTrue(panels.isNotEmpty(), "the panels are there")
            val sizes = boundsTagged("$DRIVEN_SIZE:")
            assertTrue(sizes.isNotEmpty(), "the plate's sizes are written")
            sizes.flatMap { size -> panels.filter { it.overlaps(size) }.map { panel -> "$zoom: $size under $panel" } }
        }
        assertEquals(emptyList(), under.flatten(), "no size's text under a panel")
    }

    private companion object {
        val ZOOMS = listOf(1.0, 0.8, 0.6, 0.45, 0.35)
    }
}
