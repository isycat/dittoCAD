package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * An extrusion's depth has a handle (regression case 203): a new one, selected as it is made, shows the handle that drags
 * its depth from wherever it is seen, and the inspector edits the same depth.
 */
@OptIn(ExperimentalTestApi::class)
class DepthHandleTest {
    private val session = Session(Part(), "depth")

    private fun extruded() = session.run {
        newSketch()
        // The view turns to look at the sketch square on, as the viewport eases it there.
        view.turning?.let { view.camera = view.camera.turnedTo(it) }
        view.turning = null
        val sketch = checkNotNull(view.sketch.feature)
        editSketch(sketch) { it.withCircle(Placed.Free(Vec2(0.0, 0.0)), Vec2(5.0, 0.0)) }
        sweepSketch(sketch, Sweep.EXTRUDE)
        typeDepth()
        part.features.last()
    }

    @Test
    fun aNewExtrusionShowsItsDepthHandleFromEveryView() {
        val made = extruded()
        assertEquals(Selection.Feature(made.id), session.view.selection, "selected as it is made")
        StandardView.entries.forEach { standard ->
            session.view.camera = session.view.camera.turnedTo(standard.direction)
            val (feature, handles) = assertNotNull(handlesShown(session), "handles seen from the ${standard.title}")
            assertEquals(made.id, feature)
            assertNotNull(
                handles.firstOrNull {
                    sizeLabelOf(it) == SizeField.DISTANCE.label && it.drags
                },
                "its depth from the ${standard.title}",
            )
        }
    }

    @Test
    fun aSketchSweptWhileSeenSquareOnTurnsTheViewSoItsDepthShows() {
        val made = extruded()
        // Its sketch was drawn square on; the view turns three-quarters, from the side it was seen from.
        val turning = assertNotNull(session.view.turning, "the view turns")
        assertTrue((turning.normalized() dot Vec3.Z) > 0.5, "still from above, as the sketch was seen")
        session.view.camera = session.view.camera.turnedTo(turning)
        val depth = handlesShown(session)!!.second.first { sizeLabelOf(it) == SizeField.DISTANCE.label }
        val drawn = assertNotNull(onScreen(depth, session.view.camera, WIDTH, HEIGHT), "drawn, not end on")
        // Most of as long on the screen as seen from the side, square to it.
        val side = assertNotNull(onScreen(depth, session.view.camera.turnedTo(Vec3.X), WIDTH, HEIGHT))
        assertTrue(drawn.pixelsPerMillimetre > side.pixelsPerMillimetre * MOST, "its depth reads on the screen")
        assertEquals(made.id, (session.view.selection as Selection.Feature).id)
    }

    @Test
    fun theDepthHandleAndTheInspectorSetTheSameDepth() = uiTest {
        val made = extruded()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        val depth = handlesShown(session)!!.second.first { sizeLabelOf(it) == SizeField.DISTANCE.label }
        session.dragTo(made.id, checkNotNull(depth.drag(depth.length + 5)))
        waitForIdle()
        val distance = (session.part.feature(made.id).definition as ExtrudeFeature).distance
        assertEquals("15 mm", distance, "dragged 5 mm deeper")
        onNode(
            androidx.compose.ui.test.hasText("15", substring = true) and androidx.compose.ui.test.hasContentDescription("Distance") and
                !androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(SIZE_EDITOR)),
        ).assertExists()
    }

    private companion object {
        const val WIDTH = 800
        const val HEIGHT = 600
        const val MOST = 0.6f
    }
}
