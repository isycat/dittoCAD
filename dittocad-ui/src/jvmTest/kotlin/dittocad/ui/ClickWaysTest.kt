package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.kernel.geometry.Line
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.EdgeKey
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A click that picks an edge asks each construction way once whether it places something from it: the action bar and
 * the hold tools asked every way twice over and more (67 datums for 30 ways), each building its datum, its corners and links, on the
 * window's thread (a 53 ms click frame on the Wabeco support, 2026-11-26). Counted, never timed.
 */
@OptIn(ExperimentalTestApi::class)
class ClickWaysTest {
    @Test
    fun aClickAsksEachWayOnceWhetherItPlacesAnything() = uiTest {
        val (part, box) = Part().adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
        val session = Session(part, "box")
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        repeat(3) { mainClock.advanceTimeByFrame() }
        waitForIdle()
        val body = session.evaluation.solids.values.single()
        val ways = HoldTools.ALL.sumOf { it.ways.size }
        body.edges.filter { it.curve is Line }.take(PICKS).forEach { edge ->
            val faces = body.faces.filter { edge in it.edges }.map { it.name }.toSet()
            val before = workspace.waysPlaced.built
            session.view.select(Selection.Edges(listOf(EdgeKey(box.value, edge, faces))))
            repeat(3) { mainClock.advanceTimeByFrame() }
            waitForIdle()
            val built = workspace.waysPlaced.built - before
            assertTrue(built in 1..ways, "$built datums built for $ways ways, for one click")
        }
    }

    private companion object {
        const val PICKS = 4
    }
}
