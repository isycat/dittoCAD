package dittocad.ui

import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.makerOf
import dittocad.viewport.Annotation
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A fillet's radius and a chamfer's distance drawn on the model, driven by the blend: picked, they edit its size. */
class BlendSizesTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
        "block",
    )

    // The top's edge with the first side, as it is before it is blended: a point of it and its direction.
    private val sharp = Blends.edgesBetween(
        session.evaluation.solids.getValue(BodyId("F1")),
        FaceName("F1.top"),
        FaceName("F1.side0"),
    ).single()
    private val sharpAt = sharp.startVertex.position
    private val sharpAlong = (sharp.endVertex.position - sharp.startVertex.position).normalized()

    private fun blended(shape: BlendShape, size: String): Feature {
        val faces = setOf(FaceName("F1.top"), FaceName("F1.side0"))
        session.blend(Blended(listOf(EdgeKey("F1", sharp, faces))), shape)
        val blend = session.part.features.last()
        session.update(blend.id) { it.copy(definition = (it.definition as BlendFeature).copy(size = size)) }
        assertEquals(emptyList(), session.evaluation.problems)
        return session.part.features.last()
    }

    private fun madeBy(feature: Feature): FaceKey = session.view.shown.faces.single { makerOf(it.face.name) == feature.id }

    private fun sizesOf(feature: Feature, onFace: ((Vec3) -> Boolean)? = null) =
        drivenSizes(feature, session.evaluation.parameters.inScope, session.view.camera, onFace, scene = session.view.shown)

    /** How far [point] lies from the line the sharp edge ran along. */
    private fun offSharp(point: Vec3): Double = (point - sharpAt).let { (it - sharpAlong * (it dot sharpAlong)).length }

    @Test
    fun turningTheViewFindsAChamfersPlacesOnceAndReadsItsArrowsAwayFromTheViewer() {
        val chamfer = blended(BlendShape.CHAMFER, "2 mm")
        val start = session.view.camera
        val found = blendPlacesFound.count
        val slots = drivenSlots(chamfer, session.evaluation.parameters.inScope, scene = session.view.shown)
        assertEquals(found + 1, blendPlacesFound.count, "places found once, as the sizes are found")
        repeat(TURNS) { step ->
            session.view.camera = start.orbited(STEP * (step + 1), 0.0)
            val size = assertIs<Annotation.Span>(slots.at(SizeView(session.view.camera)).single().annotation)
            // Its arrows read along the edge the way that does not face the viewer, at every turn.
            assertTrue((checkNotNull(size.normal) dot session.view.camera.facing) <= 0.0, "arrows facing the viewer at turn $step")
        }
        assertEquals(found + 1, blendPlacesFound.count, "places found again as the view turned")
    }

    @Test
    fun turningTheViewFindsABlendsHandlesOnce() {
        val chamfer = blended(BlendShape.CHAMFER, "2 mm")
        session.view.select(Selection.Feature(chamfer.id))
        val start = session.view.camera
        val first = checkNotNull(handlesShown(session)).second
        val found = madeHandlesFound.count
        repeat(TURNS) { step ->
            session.view.camera = start.orbited(STEP * (step + 1), 0.0)
            assertEquals(first.size, checkNotNull(handlesShown(session)).second.size, "handles at turn $step")
        }
        assertEquals(found, madeHandlesFound.count, "handles found again as the view turned")
    }

    @Test
    fun aFilletShowsItsRadiusFromItsAxisOutToTheFaceDrivenByTheBlend() {
        val fillet = blended(BlendShape.FILLET, "3 mm")
        val size = sizesOf(fillet).single()
        assertEquals("Radius", size.label)
        assertEquals("3 mm", size.expression)
        val radius = assertIs<Annotation.Radius>(size.annotation)
        assertEquals("R 3", radius.text)
        assertEquals(3.0, radius.centre.distanceTo(radius.to), 1e-9)
        val axis = (madeBy(fillet).face.surface as Cylinder).frame
        assertEquals(0.0, (radius.centre - axis.origin).let { (it - axis.z * (it dot axis.z)).length }, 1e-9, "from the axis")
    }

    @Test
    fun aChamferShowsItsDistanceFromItsEdgeBackToWhereTheBevelledEdgeWas() {
        val chamfer = blended(BlendShape.CHAMFER, "2 mm")
        val size = sizesOf(chamfer).single()
        assertEquals("Distance", size.label)
        val span = assertIs<Annotation.Span>(size.annotation)
        assertEquals("2", span.text)
        assertEquals(2.0, span.from.distanceTo(span.to), 1e-9)
        assertEquals(0.0, offSharp(span.to), 1e-9, "it ends on the edge the chamfer took away")
        assertEquals(2.0, offSharp(span.from), 1e-9)
        val away = span.away!!
        assertTrue(away == Vec3.Z || (away dot Vec3.Z) == 0.0, "set off out of the face it lies along")
        assertEquals(0.0, (span.to - span.from) dot away, 1e-9)
    }

    @Test
    fun eachChamferDistanceEditsItsOwnSideAndTheHandleScalesBoth() {
        val feature = blended(BlendShape.CHAMFER, "3 mm")
        val blend = feature.definition as BlendFeature
        session.setDefinition(feature.id, blend.copy(second = "2 mm", along = FaceReference("F1.top")))
        val sizes = sizesOf(session.part.feature(feature.id))
        assertEquals(listOf("Distance", "Second distance"), sizes.map { it.label })
        val spans = sizes.map { assertIs<Annotation.Span>(it.annotation) }
        assertEquals(Vec3.Z, spans.first().away)
        assertEquals(3.0, offSharp(spans.first().from), 1e-9)
        assertEquals(2.0, offSharp(spans.last().from), 1e-9)
        spans.forEach { assertEquals(0.0, offSharp(it.to), 1e-9) }
        session.setDrivenSize(feature.id, sizes.last(), "4 mm")
        session.view.select(Selection.Feature(feature.id))
        val handle = checkNotNull(handlesShown(session)).second.first { it.name == HandleName.DISTANCE }
        assertEquals(-2.4, handle.length, 1e-9)
        session.dragTo(feature.id, checkNotNull(handle.drag(handle.length / 2)))
        assertEquals(listOf("1.5 mm", "2 mm"), sizesOf(session.part.feature(feature.id)).map { it.expression })
        assertEquals(emptyList(), session.evaluation.problems)
    }

    @Test
    fun theSizeEditsTheBlendWhereverItIsDrawn() {
        val fillet = blended(BlendShape.FILLET, "3 mm")
        session.setDrivenSize(fillet.id, sizesOf(fillet).single(), "4 mm")
        assertEquals("4 mm", (session.part.features.last().definition as BlendFeature).size)
        assertEquals(emptyList(), session.evaluation.problems)
        val radius = assertIs<Annotation.Radius>(sizesOf(session.part.features.last()).single().annotation)
        assertEquals(4.0, radius.centre.distanceTo(radius.to), 1e-9)
    }

    @Test
    fun aPickedFilletFaceShowsTheBlendsRadiusInPlaceOfItsOwn() {
        val fillet = blended(BlendShape.FILLET, "3 mm")
        val face = madeBy(fillet)
        session.view.select(face)
        val driven = sizesOf(fillet, onFaceOf(face))
        assertIs<Annotation.Radius>(driven.single().annotation)
        assertTrue(annotationsOf(session, driven).none { it is Annotation.Radius }, "its own radius is the blend's, drawn once")
        val (shown, edits) = session.faceSizeFields(face).first()
        assertIs<Annotation.Radius>(shown)
        assertEquals("Radius", edits?.label)
    }

    @Test
    fun aPickedChamferFaceShowsTheBlendsDistanceInPlaceOfItsWidthAcross() {
        val chamfer = blended(BlendShape.CHAMFER, "2 mm")
        val face = madeBy(chamfer)
        assertIs<Plane>(face.face.surface)
        session.view.select(face)
        val driven = sizesOf(chamfer, onFaceOf(face))
        assertEquals("Distance", driven.single().label)
        val own = annotationsOf(session, driven).filterIsInstance<Annotation.Span>()
        assertEquals(listOf("40"), own.map { it.text }, "its length along the edge, not its width across")
        val fields = session.faceSizeFields(face)
        assertEquals(listOf("Distance", null), fields.map { it.second?.label })
        assertEquals("40 mm", fields[1].first.text)
    }

    private companion object {
        const val TURNS = 12
        const val STEP = 0.5
    }
}
