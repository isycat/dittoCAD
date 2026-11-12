package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Moving construction geometry and the move handle's origin point (owner reports 241, 242, 243): a plane moves only
 * along its own normal, whichever way it faces; a line only square to itself; a ray and a point every way; the origin
 * point lies in the model as the arrows do; and a plane is picked wherever it shows, near its edge too.
 */
@OptIn(ExperimentalTestApi::class)
class DatumMoveTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)

    init {
        sample.view.camera = sample.view.camera.turnedTo(StandardView.ISOMETRIC.direction)
    }

    private fun place(datum: Datum): FeatureId {
        sample.add("datum", ConstructionFeature(datum))
        return sample.part.features.last().id
    }

    /** The axes the move handle of [feature], selected, has arrows along: a model axis by its index, a normal by its direction. */
    private fun arrowsOf(feature: FeatureId): List<Handle> {
        sample.view.select(Selection.Feature(feature))
        return assertNotNull(handlesShown(sample)).second.filter { it.gizmoAxis != null }
    }

    @Test
    fun aPlaneMovesOnlyAlongItsOwnNormalALineSquareToItselfARayAndAPointEveryWay() {
        assertEquals(listOf(2), arrowsOf(place(Datum.Plane(SketchPlane.XY))).map { it.gizmoAxis }, "a plane parallel to XY: along Z alone")
        assertEquals(listOf(0), arrowsOf(place(Datum.Plane(SketchPlane.YZ))).map { it.gizmoAxis }, "parallel to YZ: along X alone")
        assertEquals(listOf(1, 2), arrowsOf(place(Datum.Line(Axis.X))).map { it.gizmoAxis }, "a line along X: square to it")
        assertEquals(
            listOf(0, 1, 2),
            arrowsOf(place(Datum.Line(Axis.X, runs = Direction.ALONG))).map {
                it.gizmoAxis
            },
            "a ray: its start every way",
        )
        assertEquals(listOf(0, 1, 2), arrowsOf(place(Datum.Point())).map { it.gizmoAxis }, "a point: every way")
    }

    @Test
    fun aSlantedPlaneMovesAlongItsOwnNormalItsThreePointsTogether() {
        val points = listOf(listOf("0 mm", "0 mm", "0 mm"), listOf("10 mm", "0 mm", "10 mm"), listOf("0 mm", "10 mm", "0 mm"))
        val slanted = place(Datum.ThroughPoints(points))
        val before = assertIs<DatumGeometry.Plane>(sample.evaluation.datums[slanted]).frame
        val arrow = arrowsOf(slanted).single()
        assertTrue(abs(abs(arrow.direction dot before.z) - 1) < 1e-9, "one arrow, along the plane's own normal: ${arrow.direction}")
        sample.dragTo(slanted, assertNotNull(arrow.drag(arrow.length + 5.0)))
        val after = assertIs<DatumGeometry.Plane>(sample.evaluation.datums[slanted]).frame
        assertEquals(1.0, abs(after.z dot before.z), 1e-9, "still facing the same way")
        assertEquals(5.0, abs((after.origin - before.origin) dot before.z), 1e-2, "5 mm along its normal")
    }

    @Test
    fun theMoveHandlesOriginPointLiesInTheModelAsItsArrowsDo() = runComposeUiTest {
        sample.view.select(Selection.Feature(FeatureId("F3")))
        setContent { App(Workspace(sample)) }
        val size = onNodeWithContentDescription("model view").fetchSemanticsNode().size
        val arrows = assertNotNull(handlesShown(sample)).second.filter { it.gizmoAxis != null }
        val seen = Seen(sample.view.camera, size.width, size.height)
        val drawn = with(density) { drawnHandles(arrows, seen) }.single { it.grab is Grab.Centre }
        val origin = arrows.first().at
        // Every corner it draws is where a corner of a cube about the origin, square to the axes, shows.
        val cubeCorners = listOf(-1.0, 1.0).flatMap { x -> listOf(-1.0, 1.0).flatMap { y -> listOf(-1.0, 1.0).map { z -> Vec3(x, y, z) } } }
        val half = assertNotNull(gizmoReach(arrows.first(), sample.view.camera, size.width, size.height, 6f * density.density))
        val shown = cubeCorners.map { corner ->
            val at = assertNotNull(sample.view.camera.project(origin + corner * half, size.width, size.height)).pixel
            Offset(at.x.toFloat(), at.y.toFloat())
        }
        drawn.outlines.flatten().forEach { corner ->
            assertTrue(
                shown.any {
                    (it - corner).getDistance() < 0.5f
                },
                "$corner is a corner of the cube in the model, not of a square facing the screen",
            )
        }
        assertEquals(3, drawn.outlines.size, "the three faces turned to the eye")
    }

    @Test
    fun aPlaneIsPickedNearItsEdgeToo() = runComposeUiTest {
        val deck = place(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "-30 mm")))
        sample.view.select(Selection.Empty)
        sample.view.isolate(Showing(datums = sample.evaluation.datums.keys))
        // The panels folded, so the point picked stands under none whatever the window's size.
        val workspace = Workspace(sample)
        Panel.entries.forEach { workspace.panels[it] = workspace.panels[it].copy(collapsed = true) }
        setContent { App(workspace) }
        waitForIdle()
        val reach = DatumReach.of(sample)
        val plane = assertIs<DatumGeometry.Plane>(sample.evaluation.datums[deck])
        // Just inside its edge, where it is drawn as fully as in its middle.
        val near = reach.centreOf(plane) + plane.frame.y * (reach.half * 0.9)
        val at = pixel(near)
        onNodeWithContentDescription("model view").performMouseInput { moveTo(at) }
        waitForIdle()
        onNodeWithContentDescription("model view").performMouseInput { click(at) }
        waitForIdle()
        assertEquals(Selection.Feature(deck), sample.view.selection, "picked near its edge")
    }

    private fun ComposeUiTest.pixel(point: Vec3): Offset {
        val size = onNodeWithContentDescription("model view").fetchSemanticsNode().size
        val at = assertNotNull(sample.view.camera.project(point, size.width, size.height)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }
}
