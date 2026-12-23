package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Deleted faces go where what made them left them: the faces a cut made are deleted after the cut, though what adds
 * comes before what cuts where nothing else says.
 */
class FaceDeleteOrderTest {
    @Test
    fun theFacesOfACutAreDeletedAfterTheCutThatMadeThem() {
        val stepped = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first.adding(
            "step",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("20 mm", "40 mm"),
                "10 mm",
                origin = listOf("20 mm", "0 mm", "10 mm"),
                operation = Operation.Cut(),
            ),
        ).first
        val step = Evaluator().evaluate(stepped).solids.getValue(BodyId("F1")).faces.map { it.name.value }.filter { it.startsWith("F2") }
        assertEquals(2, step.size, "the step's floor and wall: $step")
        val healed = Evaluator().evaluate(stepped.adding("deleted faces", FaceDeleteFeature(step.map(::FaceReference), BodyId("F1"))).first)
        assertEquals(emptyList(), healed.problems.map { it.message })
        assertEquals(32000.0, MassProperties.of(healed.solids.getValue(BodyId("F1"))).volume, 1e-6, "the step closed over, the block whole")
    }
}
