package dittocad.model

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.middleOf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A construction plane is a plane with links beside it (Model: links): its rotation held facing a face, and turned about
 * its normal to aim its x axis at a place, its location held on a place, each a link part made the one way. One
 * evaluation brings it to where its links put it, and it follows them as what they reach moves and turns.
 */
class FacingLinksTest {
    private val plate = FeatureId("F1")
    private val plane = FeatureId("F2")

    /** A plate [width] wide, 40 deep and 20 thick, and a construction plane through the part's zero, square to Z. */
    private fun part(): Part = Part().withParameter("width", "70 mm")
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("width", "40 mm"), "20 mm")).first
        .adding("plane", ConstructionFeature(Datum.Plane(SketchPlane.XY))).first

    private fun body(evaluation: Evaluation) = evaluation.bodies.getValue(BodyId(plate.value))

    private fun faceFacing(evaluation: Evaluation, way: Vec3): Face =
        body(evaluation).faces.single { it.surface is Plane && (it.normalAt(middleOf(it)) dot way) > 1 - NEAR }

    /** [part] with the plane's [names] linked to the middle of the plate's face facing [way]. */
    private fun linkedTo(document: Document, part: Part, way: Vec3, vararg names: List<String>): Document {
        val evaluation = Evaluator().evaluate(part)
        val face = faceFacing(evaluation, way)
        val anchor = assertIs<Anchor.OnFace>(facePointAt(part.id, BodyId(plate.value), face, middleOf(face), evaluation.bodies))
        return names.fold(document) { linked, held ->
            linked.linkingSnap(SnapLink(SnappedHandle(part.id, HandleOwner.Feature(plane), held), anchor))
        }
    }

    private fun planeOf(evaluation: Evaluation) = assertIs<DatumGeometry.Plane>(evaluation.datums[plane]).frame

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue((expected - actual).length <= NEAR, "$what: expected $expected, got $actual")

    @Test
    fun aPlaneHeldFacingASideAndOnItStandsOnTheSideAndFollowsItAsThePlateWidens() {
        val part = part()
        val document = linkedTo(Document.of(part), part, Vec3.X, listOf(HandleNames.FACING), HandleNames.LOCATION)
            .updatingPart(part.id) { it.withParameter("width", "90 mm") }
        val evaluation = Evaluator().evaluate(document, part.id)
        assertEquals(emptyList(), evaluation.problems)
        val frame = planeOf(evaluation)
        assertTrue(abs(abs(frame.z dot Vec3.X) - 1) <= NEAR, "the plane faces along X: ${frame.z}")
        assertEquals(90.0, frame.origin.x, NEAR, "the plane lies on the widened side")
        assertEquals(2, evaluation.links.held.size, "both parts held, none left to the window")
    }

    @Test
    fun aPostDrawnOnAHeldPlaneStandsOnTheWidenedSide() {
        val (sketched, centre) = SketchDefinition(on = plane).addingPoint(0.0, 0.0)
        val circle = sketched.addingCurve { SketchCurve.Circle(it, centre, 3.0) }.first
        val (withSketch, sketch) = part().adding("ring", SketchFeature(circle))
        val (part, post) = withSketch.adding("post", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "4 mm"))
        val document = linkedTo(Document.of(part), part, Vec3.X, listOf(HandleNames.FACING), HandleNames.LOCATION)
            .updatingPart(part.id) { it.withParameter("width", "90 mm") }
        val evaluation = Evaluator().evaluate(document, part.id)
        assertEquals(emptyList(), evaluation.problems)
        val bounds = evaluation.bodies.getValue(BodyId(post.value)).bounds
        assertEquals(4.0, bounds.max.x - bounds.min.x, NEAR, "the post runs along X from the side: $bounds")
        assertTrue(abs(bounds.min.x - 90.0) <= NEAR || abs(bounds.max.x - 90.0) <= NEAR, "and starts on the widened side: $bounds")
    }

    @Test
    fun aPlaneHeldFacingATopTurnedTenDegreesFacesItAsTurned() {
        val turn =
            FaceRotation(FaceReference("${plate.value}.top"), RotationAxis.Fixed(listOf(0.0, 0.0, 20.0), listOf(0.0, 1.0, 0.0)), "10 deg")
        val part = part()
        val document = linkedTo(Document.of(part), part, Vec3.Z, listOf(HandleNames.FACING), HandleNames.LOCATION)
            .updatingPart(part.id) { it.updating(plate) { feature -> feature.copy(faceRotations = listOf(turn)) } }
        val evaluation = Evaluator().evaluate(document, part.id)
        assertEquals(emptyList(), evaluation.problems)
        val top = body(evaluation).faces.single { it.name.value == "${plate.value}.top" }
        val normal = top.normalAt(middleOf(top)).normalized()
        assertTrue(abs(normal.x) > sin(PI / 36), "the top is turned: $normal")
        assertTrue(
            abs(abs(planeOf(evaluation).z dot normal) - 1) <= NEAR,
            "the plane faces the turned top: ${planeOf(evaluation).z} and $normal",
        )
        // Its location is written as a drag writes it, to the notation's places, along its own turned axes.
        assertTrue(abs(planeOf(evaluation).z dot (planeOf(evaluation).origin - middleOf(top))) <= WRITTEN, "and lies in it")
    }

    @Test
    fun aPlaneAimedAtAPlaceTurnsItsXAxisTowardsIt() {
        val part = part()
        val evaluation = Evaluator().evaluate(part)
        val top = faceFacing(evaluation, Vec3.Z)
        // Its middle is (width / 2, 20, 20): from the part's zero the plane's x axis turns towards it about Z.
        val corner = assertIs<Anchor.OnFace>(facePointAt(part.id, BodyId(plate.value), top, Vec3(35.0, 20.0, 20.0), evaluation.bodies))
        val document = Document.of(
            part,
        ).linkingSnap(SnapLink(SnappedHandle(part.id, HandleOwner.Feature(plane), listOf(HandleNames.AIMING)), corner))
        val aimed = Evaluator().evaluate(document, part.id)
        assertEquals(emptyList(), aimed.problems)
        val length = Vec3(35.0, 20.0, 0.0).length
        assertNear(Vec3(35.0 / length, 20.0 / length, 0.0), planeOf(aimed).x, "its x axis towards the place, about its normal")
        assertNear(Vec3.Z, planeOf(aimed).z, "its normal as it was")
    }

    private companion object {
        const val NEAR = 1e-6
        const val WRITTEN = 1e-3
    }
}
