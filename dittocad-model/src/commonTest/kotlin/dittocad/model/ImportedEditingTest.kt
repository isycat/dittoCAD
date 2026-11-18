package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A solid read from a STEP file is a solid like any other (owner, 2026-11-12): its faces push and pull, its edges
 * blend, a cut cuts it and an extrusion of its face adds to it, each as on a solid dittoCAD made.
 */
class ImportedEditingTest {
    private val block = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()
    private val part: Part = StepDocuments.read(
        StepExport.write("block", listOf(StepSolid("block", block)), "2026-11-12T00:00:00"),
        "block.step",
    ).document.parts.single()
    private val id = part.features.single().id
    private val body = BodyId.of(id)
    private fun face(name: String) = FaceReference("${id.value}/block.$name")

    private fun volume(changed: Part): Double {
        val evaluation = Evaluator().evaluate(changed)
        assertEquals(emptyList(), evaluation.problems.map { it.said.toString() })
        val solid = evaluation.bodies.getValue(body)
        assertEquals(emptyList(), BodyCheck.findings(solid).map { it.message })
        return MassProperties.of(solid).volume
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun itsFacePushesAndPulls() {
        assertNear(80.0, volume(part), "as read")
        assertNear(80.0 + 40.0 * 3, volume(part.adding("pull", FaceMoveFeature(face("top"), "3 mm")).first), "pulled 3 mm")
        assertNear(80.0 - 40.0 * 1, volume(part.adding("push", FaceMoveFeature(face("top"), "-1 mm")).first), "pushed 1 mm")
    }

    @Test
    fun itsEdgesBlend() {
        val edges = listOf(EdgeReference(face("side0"), face("top")))
        for (shape in BlendShape.entries) {
            val blended = volume(part.adding("round", BlendFeature(edges, "0.5 mm", shape)).first)
            assertTrue(blended < 80.0 && blended > 78.0, "a ${shape.word} takes a little: $blended")
        }
        val whole =
            volume(
                part.adding("round", BlendFeature(emptyList(), "0.5 mm", BlendShape.CHAMFER, faces = listOf(face("top")))).first,
            )
        assertTrue(whole < 80.0, "a face's edges chamfer: $whole")
    }

    @Test
    fun aCutCutsIt() {
        val cut = ExtrudeFeature(
            ProfileDefinition.Rectangle("2 mm", "2 mm"),
            "10 mm",
            origin = listOf("4 mm", "1 mm", "-5 mm"),
            operation = Operation.Cut(),
        )
        assertNear(80.0 - 2.0 * 2.0 * 2.0, volume(part.adding("hole", cut).first), "a hole through it")
    }

    @Test
    fun anExtrusionOfItsFaceAddsToIt() {
        val raised = ExtrudeFeature(
            ProfileDefinition.Face(FaceLink(body, face("top").value)),
            "1 mm",
            operation = Operation.Add(),
        )
        assertNear(80.0 + 40.0, volume(part.adding("raise", raised).first), "its top extruded 1 mm onto it")
    }
}
