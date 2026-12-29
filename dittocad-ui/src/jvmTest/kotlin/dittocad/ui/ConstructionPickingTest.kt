package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Construction geometry is picked where it is drawn and seen (owner, 2026-11-16): a point on a face, on an edge's
 * middle or at a vertex, and a line along an edge where it runs past it, are each picked by a click on them, and listed
 * by a press held on them. A point hidden behind the model is not clicked, the face in front is, but a held press lists
 * it ("if the point is behind, that's fine ... I should be able to get it from the hold click menu"; "we don't want all
 * points to suddenly sit on top of everything").
 */
@OptIn(ExperimentalTestApi::class)
class ConstructionPickingTest {
    private val cases = listOf(
        "point on a face" to (Datum.Point(listOf("20 mm", "30 mm", "20 mm")) to Vec3(20.0, 30.0, 20.0)),
        "point on an edge" to (Datum.Point(listOf("35 mm", "0 mm", "20 mm")) to Vec3(35.0, 0.0, 20.0)),
        // Report 547's screenshot: a midpoint standing clear of the model, nothing behind it.
        "point off the model" to (Datum.Point(listOf("20 mm", "30 mm", "60 mm")) to Vec3(20.0, 30.0, 60.0)),
        "point at a vertex" to (Datum.Point(listOf("70 mm", "0 mm", "20 mm")) to Vec3(70.0, 0.0, 20.0)),
        "line along an edge, past the edge's end" to (Datum.Line(Axis.X, listOf("0 mm", "0 mm", "20 mm")) to Vec3(-15.0, 0.0, 20.0)),
    )

    private val hidden = "point inside a volume" to (Datum.Point(listOf("20 mm", "30 mm", "10 mm")) to Vec3(20.0, 30.0, 10.0))

    private fun ComposeUiTest.pixelOf(session: Session, at: Vec3): Offset {
        val size = onNodeWithContentDescription("model view").fetchSemanticsNode().size
        val pixel = checkNotNull(session.view.camera.project(at, size.width, size.height)).pixel
        return Offset(pixel.x.toFloat(), pixel.y.toFloat())
    }

    private fun session(datum: Datum): Pair<Workspace, FeatureId> {
        val (part, id) = SampleModel.document().adding("construction", ConstructionFeature(datum))
        return Workspace(Session(part, SampleModel.TITLE)).also { it.foldPanels() } to id
    }

    @Test
    fun aClickOnConstructionGeometryPicksItWhereItIsSeen() {
        val missed = (cases + hidden).mapNotNull { (name, case) ->
            val (datum, at) = case
            val (workspace, id) = session(datum)
            val session = checkNotNull(workspace.front)
            var picked: Selection? = null
            uiTest {
                setContent { DittoScreen(workspace) }
                waitForIdle()
                val pixel = pixelOf(session, at)
                onNodeWithContentDescription("model view").performMouseInput { click(pixel) }
                waitForIdle()
                picked = session.view.selection
            }
            val wanted = if (name == hidden.first) picked is Selection.Faces else picked == Selection.Feature(id)
            name.takeIf { !wanted }?.let { "$it: picked $picked" }
        }
        assertTrue(missed.isEmpty(), missed.joinToString("\n"))
    }

    @Test
    fun aHeldPressOnConstructionGeometryListsItSeenOrHidden() {
        val missed = (cases + hidden).mapNotNull { (name, case) ->
            val (datum, at) = case
            val (workspace, id) = session(datum)
            val session = checkNotNull(workspace.front)
            var listed: List<Pick> = emptyList()
            uiTest {
                setContent { DittoScreen(workspace) }
                waitForIdle()
                val pixel = pixelOf(session, at)
                val view = onNodeWithContentDescription("model view")
                view.performMouseInput {
                    moveTo(pixel)
                    press()
                }
                mainClock.advanceTimeBy(1_000)
                view.performMouseInput { release() }
                waitForIdle()
                listed = session.view.through?.picks.orEmpty()
            }
            name.takeIf { Pick.OnDatum(id) !in listed }?.let { "$it: listed $listed" }
        }
        assertEquals(emptyList(), missed)
    }

    @Test
    fun aPointHiddenBehindTheModelIsDrawnFaintWhereItIs() {
        // Report 547, checked in the exe: "nothing is drawn where it was, not even faint".
        val (datum, at) = hidden.second
        val (workspace, id) = session(datum)
        val session = checkNotNull(workspace.front)
        var changed = 0
        uiTest {
            setContent { DittoScreen(workspace) }
            waitForIdle()
            val pixel = pixelOf(session, at)
            val drawn = onNodeWithContentDescription("model view").captureToImage().toPixelMap()
            session.view.setHidden(Showing(emptySet(), setOf(id)), hide = true)
            waitForIdle()
            val without = onNodeWithContentDescription("model view").captureToImage().toPixelMap()
            val near = RING_REACH
            changed = (-near..near).sumOf { dx ->
                (-near..near).count { dy ->
                    val (x, y) = pixel.x.toInt() + dx to pixel.y.toInt() + dy
                    drawn[x, y] != without[x, y]
                }
            }
        }
        assertTrue(changed > 0, "the hidden point's faint ring is drawn")
    }

    private companion object {
        // How far from a point, in pixels, its ring is looked for.
        const val RING_REACH = 12
    }
}
