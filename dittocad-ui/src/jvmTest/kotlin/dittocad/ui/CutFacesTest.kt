package dittocad.ui

import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.baseOf
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A cut's every face drags (regression case 34): its ends and its sides, picked on its tool volume, and the walls it
 * leaves in the model.
 */
class CutFacesTest {
    private val sample = Session(SampleModel.document().unlocking("thickness", "hole"), SampleModel.TITLE)
    private val hole = FeatureId("F3")
    private val tool = Session.TOOL + hole.value

    private fun dragsFrom(face: FaceKey): Boolean {
        sample.view.select(face)
        return handlesShown(sample)?.second.orEmpty().any { it.drags }
    }

    @Test
    fun everyFaceOfACutDragsFromItsToolAndFromTheWallsItLeaves() {
        sample.view.select(Selection.Feature(hole))
        val toolFaces = sample.view.shown.faces.filter { it.body == tool }
        val walls = sample.scene.faces.filter { it.body != tool && makerOf(it.face.name) == hole }
        assertTrue(toolFaces.size >= 3 && walls.isNotEmpty(), "the cut has ends, a side and walls: $toolFaces $walls")
        val stuck = (
            toolFaces.map {
                "tool ${it.face.name}" to it
            } + walls.map { "wall ${it.face.name}" to it }
            ).mapNotNull { (what, face) ->
            // The tool shows while the cut is selected or one of its faces is picked.
            sample.view.select(Selection.Feature(hole))
            what.takeUnless { dragsFrom(sample.view.shown.faces.first { it.body == face.body && it.face.name == face.face.name }) }
        }
        assertTrue(stuck.isEmpty(), "faces with no handle that drags: $stuck")
    }

    @Test
    fun onePieceOfAFaceACutSplitPressesAndPullsAlone() {
        // The hole splits the plate's end face in two: each piece drags alone, the other staying where it is.
        val pieces = sample.scene.faces.filter {
            it.body == "F1" && baseOf(it.face.name).value == "F1.side1" &&
                it.face.name.value != "F1.side1"
        }
        assertEquals(2, pieces.size, "two pieces: ${sample.scene.faces.map { it.face.name }}")
        val (one, other) = pieces
        sample.view.select(one)
        val (key, handles) = assertNotNull(handlesShown(sample))
        val pull = handles.single()
        assertEquals(null, key, "not the plate's width, which would move both pieces")
        sample.dragTo(key, checkNotNull(pull.drag(pull.length + 5.0)))
        val pressPull = sample.part.features.single { it.definition is FaceMoveFeature }
        assertEquals(one.face.name.value, (pressPull.definition as FaceMoveFeature).face.value, "that piece alone")
        val stayed = sample.scene.faces.first { it.body == "F1" && it.face.name == other.face.name }
        assertEquals(other.face.bounds, stayed.face.bounds, "the other piece stays where it was")
    }

    @Test
    fun aPiecePressedInStopsAtTangencyWithTheHole() {
        // Regression case 272: the end face's piece beside the hole moves itself, nothing carved, as far as tangency.
        val piece = sample.scene.faces.first {
            it.body == "F1" && baseOf(it.face.name).value == "F1.side1" &&
                it.face.name.value != "F1.side1"
        }
        sample.view.select(piece)
        // Its reach is worked out once the pointer is on its handle (report 552).
        sample.view.overHandle = assertNotNull(handlesShown(sample)).second.single().name
        val (key, handles) = assertNotNull(handlesShown(sample))
        val press = handles.single()
        assertEquals(-8.0, assertNotNull(press.reach).start, 1e-9, "in to tangency with the hole itself")
        val before = sample.scene.bodies.first { it.id == "F1" }.body.faces.map { it.name }.toSet()
        sample.dragTo(key, checkNotNull(press.drag(press.length - 20.0)))
        assertEquals(emptyList(), sample.evaluation.problems, "pressed as far as it goes, and no further")
        assertEquals(
            "-8 mm",
            (
                sample.part.features.single {
                    it.definition is FaceMoveFeature
                }.definition as FaceMoveFeature
                ).distance,
        )
        assertEquals(before, sample.scene.bodies.first { it.id == "F1" }.body.faces.map { it.name }.toSet(), "no face added, none cut")
    }
}
