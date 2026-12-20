package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.kernel.math.Vec3
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The move handle at a selected feature's origin (regression case 139): an arrow along each of X, Y and Z that moves the
 * origin exactly, as one edit; nothing where there is no origin, never the centre.
 */
@OptIn(ExperimentalTestApi::class)
class MoveHandleTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val hole = FeatureId("F3")

    private fun originOf(id: FeatureId) = (sample.part.feature(id).definition as ExtrudeFeature).origin

    private fun arrows(id: FeatureId) = originHandlesOf(sample.part.feature(id), sample.evaluation.parameters.inScope)

    @Test
    fun aVolumeWithAnOriginHasAnArrowAlongEachAxisThere() {
        val arrows = arrows(hole)
        assertEquals(HandleName.ORIGIN, arrows.map { it.name })
        assertTrue(arrows.all { it.at == Vec3(70.0, 20.0, 30.0) }, "all on the cut's origin")
        assertEquals(listOf(Vec3.X, Vec3.Y, Vec3.Z), arrows.map { it.direction })
        assertEquals(listOf(70.0, 20.0, 30.0), arrows.map { it.length }, "each shows its coordinate")
        assertTrue(arrows.all { it.free && it.drags }, "positions, which drag")
    }

    @Test
    fun whatHasNoOriginOfItsOwnHasNoMoveHandle() {
        val (withSketch, sketch) = Part().adding("sketch", SketchFeature(SketchDefinition()))
        val (part, sketched) = withSketch.adding("swept", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "10 mm"))
        assertEquals(emptyList(), originHandlesOf(part.feature(sketched), emptyMap()), "a sketched extrusion starts on its sketch")
        assertEquals(3, originHandlesOf(part.feature(sketch), emptyMap()).size, "which has its own")
        val onPlane = Feature(FeatureId("F9"), "on a plane", SketchFeature(SketchDefinition(on = FeatureId("F1"))))
        assertEquals(emptyList(), originHandlesOf(onPlane, emptyMap()), "a sketch on a plane is placed by the plane")
        val plane = Feature(FeatureId("F8"), "plane", ConstructionFeature(Datum.Plane(origin = listOf("1 mm", "2 mm", "-3 mm"))))
        assertEquals(listOf(-3.0), originHandlesOf(plane, emptyMap()).map { it.length }, "a construction plane has one, along its normal")
    }

    @Test
    fun aParameterIsSetThroughItsNameAndAFormulaIsNotDragged() {
        val feature = Feature(
            FeatureId("F7"),
            "pin",
            ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "5 mm", origin = listOf("thickness", "thickness / 2", "-3 mm")),
        )
        val arrows = originHandlesOf(feature, sample.evaluation.parameters.inScope)
        assertEquals(Target.Parameter("thickness"), (arrows[0].moves as Moves.Numbers).terms.single().number)
        assertFalse(arrows[1].drags, "a formula gives it")
        assertEquals(-3.0, arrows[2].length, "a position below nothing")
    }

    @Test
    fun aDragWritesTheOriginExactlyWhateverHasIt() {
        sample.dragTo(hole, arrows(hole)[0].drag(82.5)!!)
        sample.dragTo(hole, arrows(hole)[2].drag(-4.25)!!)
        assertEquals(listOf("82.5 mm", "20 mm", "-4.25 mm"), originOf(hole))
        val datum = Session(Part().adding("axis", ConstructionFeature(Datum.Line())).first, "datum")
        val line = FeatureId("F1")
        datum.dragTo(line, originHandlesOf(datum.part.feature(line), emptyMap())[1].drag(12.0)!!)
        val moved = (datum.part.feature(line).definition as ConstructionFeature).datum
        assertEquals(listOf("0 mm", "12 mm", "0 mm"), moved.origin)
        val drawn = Session(Part().adding("sketch", SketchFeature(SketchDefinition())).first, "sketch")
        val sketch = FeatureId("F1")
        drawn.dragTo(sketch, originHandlesOf(drawn.part.feature(sketch), emptyMap())[0].drag(0.1)!!)
        assertEquals("0.1 mm", (drawn.part.feature(sketch).definition as SketchFeature).sketch.origin[0])
    }

    @Test
    fun aSelectedVolumeShowsTheMoveHandleAndADragMovesItsOriginAsOneEdit() = uiTest {
        sample.view.select(Selection.Feature(hole))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$DRAG_HANDLE:${HandleName.ORIGIN[1]}").assertExists()
        onNodeWithTag("$DRAG_HANDLE:${HandleName.ORIGIN[2]}").assertExists()
        onNodeWithTag("$DRAG_HANDLE:${HandleName.ORIGIN[0]}").performMouseInput {
            moveTo(center)
            press()
            repeat(6) { moveBy(Offset(10f, 0f), delayMillis = 16) }
            release()
        }
        waitForIdle()
        val moved = originOf(hole)[0]
        assertTrue(moved.removeSuffix(" mm").toDouble() > 70.0, "dragged to the right, X grows: $moved")
        assertEquals(listOf("20 mm", "30 mm"), originOf(hole).drop(1), "only X moves")
        sample.undo()
        assertEquals("70 mm", originOf(hole)[0], "one undo takes the whole drag back")
    }

    @Test
    fun aClickOnAnArrowWaitsForATargetAndOpensItsCoordinateForTyping() = uiTest {
        sample.view.select(Selection.Feature(hole))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$DRAG_HANDLE:${HandleName.ORIGIN[1]}").performMouseInput { click(center) }
        waitForIdle()
        assertEquals(HandleName.ORIGIN[1], sample.view.reaching?.handle?.name, "it waits for a target")
        onModel(HandleName.ORIGIN[1]).performTextReplacement("25")
        onModel(HandleName.ORIGIN[1]).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("25 mm", originOf(hole)[1], "a bare number is millimetres, written out")
    }

    @Test
    fun anElementHasTheMoveHandleAndThePartEditedAndAFaceDoNot() {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        bracket.view.select(Selection.Element(bracket.part.elements.first().id))
        assertEquals(3, handlesShown(bracket)?.second.orEmpty().count { it.gizmoAxis != null }, "an element has its origin")
        bracket.view.select(Selection.Part(bracket.active))
        // The part being edited is the frame the view draws in: moving it would move nothing in view.
        assertEquals(0, handlesShown(bracket)?.second.orEmpty().count { it.gizmoAxis != null }, "the part edited has none")
        bracket.view.select(Selection.Empty)
        assertEquals(null, handlesShown(bracket), "nothing selected, nothing to move")
        val face = sample.scene.faces.first { makerOf(it.face.name) == FeatureId("F1") }
        sample.view.select(face)
        assertTrue(handlesShown(sample)?.second.orEmpty().none { it.gizmoAxis != null }, "a face moves by its own handle")
    }

    private fun ComposeUiTest.onModel(label: String) =
        onNode(hasTestTag("$NUMBER_FIELD:$label") and hasAnyAncestor(hasTestTag(SIZE_EDITOR)))
}
