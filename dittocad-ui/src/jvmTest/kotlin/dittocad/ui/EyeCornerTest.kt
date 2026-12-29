package dittocad.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import com.isycat.compose.ditto.Edge
import dittocad.model.document.BodyId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The view's eye stands in the bottom right corner, the view cube over it where it is there, and both beside panels that need the corner. */
@OptIn(ExperimentalTestApi::class)
class EyeCornerTest {
    private val session = Session(SampleModel.document(), "sample")
    private val workspace = Workspace(session)

    private fun ComposeUiTest.at(tag: String): Rect = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.area(): Rect = onNodeWithContentDescription("model view").fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.inspector(): Rect = workspace.at(Panel.INSPECTOR)

    @Test
    fun withRoomUnderThePanelsItStandsInTheCornerWithTheCubeOverIt() = uiTest {
        workspace.places.cube = Anchor.BOTTOM_RIGHT
        session.view.select(Selection.Body(BodyId.of(session.part.features.first().id)))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val (eye, cube) = at(VIEW_MENU) to at(VIEW_CUBE)
        assertEquals(area().right - 8f, cube.right, 1f)
        assertEquals(area().bottom - 26f, eye.center.y, 1f)
        assertEquals(eye.center.x, cube.center.x, 1f, "one middle line")
        assertTrue(cube.bottom <= eye.top)
        assertEquals(area().top + 16f, inspector().top, 1f)
        assertEquals(area().right - 16f, inspector().right, 1f)
    }

    @Test
    fun wherePanelsNeedTheCornerBothStandBesideThem() = uiTest {
        workspace.places.cube = Anchor.BOTTOM_RIGHT
        val part = (1..40).fold(session.part) { part, n -> part.withParameter("size_$n", "$n mm") }
        session.change(part)
        session.view.select(Selection.Empty)
        workspace.places.inspectorAlways(true)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val (eye, cube) = at(VIEW_MENU) to at(VIEW_CUBE)
        assertTrue(eye.right <= inspector().left && cube.right <= inspector().left, "$eye, $cube beside ${inspector()}")
        assertEquals(
            area().bottom - 16f,
            Panel.entries.filter {
                it.side == Edge.Right
            }.mapNotNull(workspace.panels::bounds).maxOf { it.bottom },
            1f,
            "which run down to the edge's margin",
        )
        assertEquals(area().bottom - 26f, eye.center.y, 1f)
        workspace.foldPanels()
        waitForIdle()
        assertEquals(area().right - 8f, at(VIEW_CUBE).right, 1f, "folded, they leave it the corner again")
    }

    @Test
    fun atATopCornerTheCubeStandsBesideThePanels() = uiTest {
        session.view.select(Selection.Body(BodyId.of(session.part.features.first().id)))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertEquals(inspector().left - 16f, at(VIEW_CUBE).right, 1f)
        session.view.select(Selection.Empty)
        waitForIdle()
        assertEquals(area().right - 26f, at(VIEW_MENU).center.x, 1f, "the eye alone in the corner")
        assertEquals(area().right - 16f, at(VIEW_CUBE).right, 1f, "and in the corner with none there")
    }
}
