package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A face's own length that ends on a round (report 513, pulling a face does what editing its dimension does): a box 276
 * long with its edges rounded 2 mm has a top 272 long; setting that to 282 pulls the end face past the round 10 mm, as
 * pulling the end face 10 mm does: the box's own length goes to 286.
 */
class SpanPastRoundTest {
    private fun box(): Pair<Session, FeatureId> {
        val (part, box) = Part().adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("107 mm", "276 mm"), "103 mm"))
        val rounded = part.adding("round", BlendFeature(emptyList(), "2 mm", BlendShape.FILLET, bodies = listOf(BodyId(box.value)))).first
        return Session(rounded, "box") to box
    }

    private fun Session.facing(x: Double, y: Double, z: Double): FaceKey = scene.faces.filter { it.face.surface is Plane }.maxBy { face ->
        (face.face.surface as Plane).frame.z.let { it.x * x + it.y * y + it.z * z }
    }

    private fun Session.lengthOf(box: FeatureId) =
        ((part.feature(box).definition as ExtrudeFeature).profile as ProfileDefinition.Rectangle).height

    @Test
    fun theTopsLengthSetPullsTheEndFacePastTheRoundAsPullingItDoes() {
        val (edited, box) = box()
        val top = edited.facing(0.0, 0.0, 1.0)
        val (index, length) = edited.faceSizeFields(top).map { it.first }.withIndex()
            .first { (_, size) -> (size as? Annotation.Span)?.let { it.from.distanceTo(it.to) > 270.0 } == true }
        val span = length as Annotation.Span
        assertEquals(272.0, span.from.distanceTo(span.to), 1e-6, "the top's own length, short of the rounds")
        val size = assertNotNull(edited.faceSpanSize(top, span, index), "set by moving the face past the round")
        edited.view.select(top)
        edited.setShownSize(top, featureOf(edited.view.selection), size, "282 mm")

        val (pulled, same) = box()
        pulled.view.select(pulled.facing(0.0, 1.0, 0.0))
        val (key, handles) = assertNotNull(handlesShown(pulled))
        val handle = handles.single()
        pulled.dragTo(key, checkNotNull(handle.drag(handle.length + 10.0)))

        assertEquals("286 mm", pulled.lengthOf(same), "pulled 10 mm")
        assertEquals(pulled.lengthOf(same), edited.lengthOf(box), "the top's length set 10 mm longer does the same")
        assertTrue(edited.evaluation.problems.isEmpty(), "${edited.evaluation.problems}")
    }
}
