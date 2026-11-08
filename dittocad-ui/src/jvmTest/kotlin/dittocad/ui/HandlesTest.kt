package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Handles on the model drag an extrusion's sizes, and a face's, as one edit; a parameter a size names keeps its link. */
@OptIn(ExperimentalTestApi::class)
class HandlesTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val plate = FeatureId("F1")

    private fun handles() = handlesOf(sample.document.feature(plate), sample.evaluation.parameters.document, sample.evaluation.sketches)

    @Test
    fun anExtrusionHasAHandleForItsDistanceAndEachSizeOfItsProfile() {
        val handles = handles()
        assertEquals(listOf(SizeField.WIDTH, SizeField.HEIGHT, SizeField.DISTANCE), handles.map { it.field })
        val distance = handles.single { it.field == SizeField.DISTANCE }
        assertEquals(20.0, distance.length)
        assertEquals(20.0, distance.at.z, "on the plate's top")
        assertEquals(Drag.Parameter("thickness", "24 mm"), distance.drag?.invoke(24.0), "a size a parameter gives drags the parameter")
        assertEquals(Drag.Number(SizeField.WIDTH, "75.5 mm"), handles.first().drag?.invoke(75.5))
    }

    @Test
    fun aSelectedFaceShowsTheHandleThatMovesIt() {
        val faces = sample.scene.faces.filter { it.body == "F1" }
        val top = faces.first { it.face.name.value.startsWith("F1.top") }
        assertEquals(listOf(SizeField.DISTANCE), handlesMoving(top, handles(), mesh = null).map { it.field })
        val back = faces.single { key -> handlesMoving(key, handles(), mesh = null).any { it.field == SizeField.HEIGHT } }
        assertTrue(abs(back.face.surface.signedDistance(dittocad.kernel.math.Vec3(35.0, 40.0, 10.0))) < 1e-9, "the side at y = 40")
    }

    @Test
    fun aDragSnapsToRoundStepsForTheZoom() {
        assertEquals(23.5, snapped(23.456, millimetresPerPixel = 0.1))
        assertEquals(23.46, snapped(23.456, millimetresPerPixel = 0.002), 1e-12)
        assertEquals(0.5, snapped(-3.0, millimetresPerPixel = 0.1), "never shorter than a step")
    }

    @Test
    fun draggingTheDistanceHandleSetsItAsOneEditThatUndoesAtOnce() = runComposeUiTest {
        sample.view.select(Selection.Feature(FeatureId("F3")))
        val hole = { (sample.document.feature(FeatureId("F3")).definition as FeatureDefinition.Extrude).distance }
        setContent { App(Workspace(sample)) }
        onNodeWithTag("$DRAG_HANDLE:Distance").performMouseInput {
            moveTo(center)
            press()
            repeat(6) { moveBy(Offset(0f, 10f), delayMillis = 16) }
            release()
        }
        waitForIdle()
        assertTrue(hole() != "-40 mm", "the cut's distance follows the drag: ${hole()}")
        assertTrue(hole().startsWith("-"), "and keeps its sign")
        sample.undo()
        assertEquals("-40 mm", hole(), "one undo takes the whole drag back")
    }

    private fun abs(value: Double) = kotlin.math.abs(value)
}
