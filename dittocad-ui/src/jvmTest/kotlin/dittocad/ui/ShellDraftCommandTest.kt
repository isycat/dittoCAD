package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.DraftFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Link
import dittocad.model.document.PlaneReference
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.linksOf
import dittocad.model.evaluation.planeReadBy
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
        assertEquals(PlaneReference.Principal(SketchPlane.XZ), draft.plane, "pulled along the part's y, which runs along the top")
        assertEquals(emptyList(), sample.evaluation.problems, "drafted, not failing")
    }

    /**
     * A draft's Neutral plane field takes a flat face clicked on the model, a construction plane clicked or chosen by
     * name, each followed through a link; the draft is made about it and its angle stays shown on the model.
     */
    @Test
    fun aDraftsNeutralPlaneIsAFlatFaceOrAConstructionPlanePickedOrChosen() {
        val plane = sample.add("plane", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "1 mm"))), select = false)
        sample.view.select(Selection.Faces(plateFaces("side")))
        workspace.runCommand(Commands.DRAFT)
        val draft = made().id
        val definition = { sample.part.feature(draft).definition as DraftFeature }
        val field = { checkNotNull(definition().values(sample, draft)).filterIsInstance<ToolInput.Reference>().single() }
        assertEquals("neutral_plane", field().name)
        assertEquals(OnModel.FACE, field().picks, "it takes a flat face picked on the model")
        assertTrue(plane.value in field().options, "and offers the part's construction planes: ${field().options}")
        val shown = {
            assertEquals(emptyList(), sample.evaluation.problems)
            drivenSizes(
                sample.part.feature(draft),
                sample.evaluation.parameters.inScope,
                sample.view.camera,
                scene = sample.view.shown,
                plane = sample.evaluation.planeReadBy(sample.part, draft),
            ).map { it.label }
        }
        val top = plateFaces("top").first()
        sample.facePicked(draft, top)
        assertEquals(PlaneReference.Face(linkTo(BodyId(top.body), top.name)), definition().plane, "the top, by a link")
        assertEquals(listOf(Link.Face((definition().plane as PlaneReference.Face).link)), sample.part.linksOf(draft))
        assertEquals(ToolInput.ON_MODEL, field().chosen)
        assertEquals(listOf(SizeField.ANGLE.label), shown(), "about the top, its angle shown")
        sample.datumPicked(draft, plane)
        assertEquals(PlaneReference.Construction(plane), definition().plane, "the plane clicked")
        assertEquals(listOf(SizeField.ANGLE.label), shown(), "about the plane, its angle shown")
        sample.setDefinition(draft, field().choose(field().options.first()))
        assertEquals(PlaneReference.Principal(SketchPlane.XY), definition().plane, "a plane parallel to the model's again")
        sample.setDefinition(draft, field().choose(plane.value))
        assertEquals(PlaneReference.Construction(plane), definition().plane, "the plane chosen by name")
        assertEquals(emptyList(), sample.evaluation.problems)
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
