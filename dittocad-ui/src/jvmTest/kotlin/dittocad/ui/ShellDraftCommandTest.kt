package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.DraftFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchPlane
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A shell and a draft made from what is picked, each a volume selected with its size to set on the model. */
class ShellDraftCommandTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val plate = FeatureId("F1")

    private fun plateFaces(role: String) = sample.view.shown.faces.filter {
        it.body == plate.value &&
            it.face.name.value.startsWith("F1.$role")
    }

    private fun made() = sample.part.features.last()

    @Test
    fun aFacePickedOpensTheShellOfTheVolumeItLiesOn() {
        assertFalse(workspace.runsOnPicks(Commands.SHELL), "nothing picked")
        val top = plateFaces("top")
        sample.view.select(Selection.Faces(top))
        assertTrue(workspace.runsOnPicks(Commands.SHELL))
        workspace.runCommand(Commands.SHELL)
        assertEquals(ShellFeature("2 mm", top.map { FaceReference(it.face.name.value) }), made().definition)
        assertEquals(Selection.Feature(made().id), sample.view.selection, "selected, its thickness to set")
        assertEquals(emptyList(), sample.evaluation.problems)
    }

    @Test
    fun aVolumePickedIsHollowedClosedAllRound() {
        sample.view.select(Selection.Feature(plate))
        workspace.runCommand(Commands.SHELL)
        assertEquals(ShellFeature("2 mm", bodies = listOf(BodyId(plate.value))), made().definition)
        assertEquals(emptyList(), sample.evaluation.problems)
    }

    @Test
    fun theFacesPickedAreDrafted() {
        sample.view.select(Selection.Feature(plate))
        assertFalse(workspace.runsOnPicks(Commands.DRAFT), "a draft tilts faces, not a volume")
        val sides = plateFaces("side")
        sample.view.select(Selection.Faces(sides))
        workspace.runCommand(Commands.DRAFT)
        assertEquals(DraftFeature(sides.map { FaceReference(it.face.name.value) }, "3 deg"), made().definition)
        assertEquals(emptyList(), sample.evaluation.problems)
        val sizes = drivenSizes(made(), sample.evaluation.parameters.inScope, sample.view.camera, scene = sample.view.shown)
        assertEquals(listOf(SizeField.ANGLE.label), sizes.map { it.label }, "its angle shown on the model")
    }

    @Test
    fun aFaceSquareToTheZIsDraftedFromAPlaneItCanBeDraftedFrom() {
        val top = plateFaces("top")
        sample.view.select(Selection.Faces(top))
        workspace.runCommand(Commands.DRAFT)
        val draft = made().definition as DraftFeature
        assertEquals(SketchPlane.XZ, draft.plane, "pulled along the part's y, which runs along the top")
        assertEquals(emptyList(), sample.evaluation.problems, "drafted, not failing")
    }

    @Test
    fun aDraftSelectedWholeLightsTheFacesItTiltsWhichKeepTheirNames() {
        val sides = plateFaces("side")
        sample.view.select(Selection.Faces(sides))
        workspace.runCommand(Commands.DRAFT)
        val lit = highlightedFaces(sample, Selection.Feature(made().id))
        assertEquals(sides.map { it.face.name }.toSet(), lit.map { it.face.name }.toSet(), "the plate's sides, as tilted")
        assertTrue(lit.all { it.body == plate.value })
    }

    @Test
    fun aCodeVolumesFaceDraftedShowsItsAngle() {
        val front = sample.view.shown.bodies.first { it.id.startsWith("F2") }.let { body ->
            body.mesh.faces.first { face -> face.normals.all { it.y < -FACING } }.let { dittocad.viewport.FaceKey(body.id, it.face) }
        }
        sample.view.select(Selection.Faces(listOf(front)))
        workspace.runCommand(Commands.DRAFT)
        assertEquals(emptyList(), sample.evaluation.problems)
        val sizes = drivenSizes(made(), sample.evaluation.parameters.inScope, sample.view.camera, scene = sample.view.shown)
        assertEquals(listOf(SizeField.ANGLE.label), sizes.map { it.label }, "its angle shown on the model")
    }

    private companion object {
        const val FACING = 0.99
    }
}
