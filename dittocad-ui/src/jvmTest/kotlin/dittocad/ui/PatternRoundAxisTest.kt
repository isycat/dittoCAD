package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.RotationAxis
import dittocad.model.evaluation.FeatureOutcome
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §1: a circular pattern takes a round face's axis, picked in the view, and follows it as edits move
 * the face; the pick is announced, and saved and read back.
 */
class PatternRoundAxisTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val view = sample.view

    // The plate's hole, of radius 8, along Z through (70, 20).
    private val hole: FaceKey get() = view.shown.faces.first { it.body == "F1" && (it.face.surface as? Cylinder)?.radius == 8.0 }

    private fun corners(id: BodyId) = sample.evaluation.solids.getValue(id).edges.flatMap {
        listOf(it.startVertex.position, it.endVertex.position)
    }

    private fun pattern(): FeatureId = sample.add("pattern", PatternFeature(FeatureId("F2"), Placement.Around(), "2"))

    private fun copy(pattern: FeatureId): BodyId = assertIs<FeatureOutcome.Done>(sample.evaluation.outcomes[pattern]).created.single()

    @Test
    fun aRoundFacePickedIsTheAxisAndItSaysSo() {
        val pattern = pattern()
        view.pickingFace = pattern
        sample.facePicked(pattern, hole)
        val placement = assertIs<Placement.Around>((sample.part.feature(pattern).definition as PatternFeature).placement)
        assertIs<RotationAxis.OfFace>(placement.about)
        assertEquals(AXIS_FROM_ROUND, view.announced?.name)
        // The block, 70 to 110 along X, turned half round the hole's axis at x 70 lies 30 to 70.
        val copied = corners(copy(pattern))
        assertTrue(copied.any { it.distanceTo(Vec3(30.0, 0.0, 0.0)) < 1e-6 }, "half round the hole: $copied")
        assertEquals(sample.document, DocumentFormat.decode(DocumentFormat.encode(sample.document)))
    }

    @Test
    fun itFollowsTheFaceAsAnEditMovesIt() {
        val pattern = pattern()
        sample.facePicked(pattern, hole)
        sample.update(FeatureId("F3")) { feature ->
            val hole = feature.definition as ExtrudeFeature
            feature.copy(definition = hole.copy(origin = listOf("80 mm", "20 mm", "30 mm")))
        }
        val copied = corners(copy(pattern))
        assertTrue(copied.any { it.distanceTo(Vec3(50.0, 0.0, 0.0)) < 1e-6 }, "half round the hole moved to x 80: $copied")
    }

    @Test
    fun aFlatFaceIsNoAxis() {
        val pattern = pattern()
        val flat = view.shown.faces.first { it.body == "F1" && it.face.surface is dittocad.kernel.geometry.Plane }
        sample.facePicked(pattern, flat)
        assertEquals(null, ((sample.part.feature(pattern).definition as PatternFeature).placement as Placement.Around).about)
    }
}
