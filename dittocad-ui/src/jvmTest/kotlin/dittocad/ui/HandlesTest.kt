package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Handles on the model move an extrusion's faces, as one edit; a parameter a size names keeps its link. */
@OptIn(ExperimentalTestApi::class)
class HandlesTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val plate = FeatureId("F1")
    private val hole = FeatureId("F3")

    private fun handles(feature: FeatureId = plate) = handlesOf(
        sample.document.feature(feature),
        sample.evaluation.parameters.document,
        sample.evaluation.sketches,
        sample.view.camera.facing,
    )

    private fun distanceOf(feature: FeatureId) = (sample.document.feature(feature).definition as FeatureDefinition.Extrude).distance

    @Test
    fun everyFaceOfARectangleExtrusionHasAHandle() {
        val handles = handles()
        assertEquals(
            listOf(
                HandleName.WIDTH,
                HandleName.HEIGHT,
                HandleName.WIDTH_START,
                HandleName.HEIGHT_START,
                HandleName.DISTANCE,
                HandleName.START,
            ),
            handles.map { it.name },
        )
        val distance = handles.single { it.name == HandleName.DISTANCE }
        assertEquals(20.0, distance.at.z, "on the plate's top")
        assertEquals(
            listOf(Change(Target.Parameter("thickness"), "24 mm")),
            distance.drag(24.0),
            "a size a parameter gives drags the parameter",
        )
        assertEquals(listOf(Change(Target.Size(SizeField.WIDTH), "75.5 mm")), handles.first().drag(75.5))
    }

    @Test
    fun theStartMovesTheOriginWithTheSizeSoTheFarSideStaysPut() {
        val start = handles().single { it.name == HandleName.START }
        assertEquals(0.0, start.at.z, "on the plate's underside")
        assertEquals(listOf(Change(Target.Parameter("thickness"), "25 mm"), Change(Target.Origin(2), "-5 mm")), start.drag(25.0))
        val near = handles().single { it.name == HandleName.WIDTH_START }
        assertEquals(listOf(Change(Target.Size(SizeField.WIDTH), "72 mm"), Change(Target.Origin(0), "-2 mm")), near.drag(72.0))
    }

    @Test
    fun aSelectedFaceShowsTheHandleThatMovesIt() {
        val faces = sample.scene.faces.filter { it.body == "F1" }
        val top = faces.first { it.face.name.value.startsWith("F1.top") }
        assertEquals(listOf(HandleName.DISTANCE), handlesMoving(top, handles(), mesh = null).map { it.name })
        val bottom = faces.first { key -> handlesMoving(key, handles(), mesh = null).any { it.name == HandleName.START } }
        assertTrue(abs(bottom.face.surface.signedDistance(Vec3(10.0, 10.0, 0.0))) < 1e-9, "the underside has its handle")
    }

    @Test
    fun aHandleReachesAPointAlongItsArrowOrARadiusOutFromItsAxis() {
        val distance = handles().single { it.name == HandleName.DISTANCE }
        assertEquals(35.0, distance.lengthReaching(Vec3(3.0, 4.0, 35.0)))
        val radius = handles(hole).single { it.name == HandleName.RADIUS }
        assertEquals(12.0, radius.lengthReaching(Vec3(70.0, 32.0, -3.0)), 1e-9)
    }

    @Test
    fun aTargetIsAVertexFirstThenAnEdgeThenThePointOnTheFace() {
        val camera = sample.view.camera
        val size = 1024 to 768
        val aim = Aim(sample.scene, dittocad.viewport.Picking(sample.scene), camera, size, snap = 10f)
        val distance = handles().single { it.name == HandleName.DISTANCE }
        fun pixel(point: Vec3) = camera.project(point, size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        val corner = aim.reachAt(distance, pixel(Vec3(0.0, 0.0, 20.0)) + Offset(3f, 2f))
        assertEquals(Snapped.VERTEX, corner?.on)
        assertTrue(corner!!.point.distanceTo(Vec3(0.0, 0.0, 20.0)) < 1e-9, "on the vertex itself: ${corner.point}")
        val edge = aim.reachAt(distance, pixel(Vec3(35.0, 0.0, 20.0)) + Offset(0f, 3f))
        assertEquals(Snapped.EDGE, edge?.on)
        assertTrue(abs(edge!!.point.z - 20.0) < 1e-6 && abs(edge.point.y) < 1e-6, "on the plate's top front edge: ${edge.point}")
        val face = aim.reachAt(distance, pixel(Vec3(20.0, 20.0, 20.0)))
        assertEquals(Snapped.FACE, face?.on)
        assertEquals(20.0, face!!.length, 1e-6, "the top's own plane is where the distance already reaches")
    }

    @Test
    fun aDragSnapsToTheZoomsStepsToLargeStepsWithCtrlAndNotAtAllWithShift() {
        assertEquals(0.5, stepFor(millimetresPerPixel = 0.1))
        assertEquals(5.0, stepFor(millimetresPerPixel = 0.1, Snap.LARGE), "large steps are ten times the zoom's")
        assertEquals(0.01, stepFor(millimetresPerPixel = 0.1, Snap.NONE), "no snap is the finest step a size is written to")
        assertEquals(23.5, snapped(23.456, 0.5))
        assertEquals(23.46, snapped(23.456, 0.01), 1e-12)
        assertEquals(0.5, snapped(-3.0, 0.5), "never shorter than a step")
    }

    @Test
    fun draggingTheDistanceShowsItFromThePressAndIsOneEditThatUndoesAtOnce() = runComposeUiTest {
        sample.view.select(Selection.Feature(hole))
        setContent { App(Workspace(sample)) }
        val grip = onNodeWithTag("$DRAG_HANDLE:${HandleName.DISTANCE}")
        grip.performMouseInput {
            moveTo(center)
            press()
        }
        onNodeWithTag(HELD_SIZE).assertExists()
        grip.performMouseInput {
            repeat(6) { moveBy(Offset(0f, 10f), delayMillis = 16) }
            release()
        }
        waitForIdle()
        onNodeWithTag(HELD_SIZE).assertDoesNotExist()
        assertTrue(distanceOf(hole) != "-40 mm", "the cut's distance follows the drag: ${distanceOf(hole)}")
        assertTrue(distanceOf(hole).startsWith("-"), "and keeps its sign")
        sample.undo()
        assertEquals("-40 mm", distanceOf(hole), "one undo takes the whole drag back")
    }

    @Test
    fun aPressThatBarelyMovesChangesNothingAndPicksTheHandleForTheNextClick() = runComposeUiTest {
        sample.view.select(Selection.Feature(hole))
        val workspace = Workspace(sample)
        setContent { App(workspace) }
        onNodeWithTag("$DRAG_HANDLE:${HandleName.DISTANCE}").performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(0f, 2f))
            release()
        }
        waitForIdle()
        assertEquals("-40 mm", distanceOf(hole), "inside the dead zone nothing moves")
        assertEquals(HandleName.DISTANCE, sample.view.reaching?.handle?.name, "a click picks the handle")
        onNodeWithTag(REACH_HINT).assertExists()
        assertTrue(workspace.runKeys("Escape"))
        assertEquals(null, sample.view.reaching, "Escape stops waiting")
    }
}
