package dittocad.model

import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.JointKind
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.AxisInference
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Hinge or slider inferred from geometry (the brief: "infer relationships from geometry"): two parts on one axis turn
 * where they also touch across it, and slide where they also touch along it.
 */
class AxisInferenceTest {
    private val p1 = PartId("P1")
    private val p2 = PartId("P2")

    /** A 40 x 40 x 10 plate with a hole of radius 5 at (20, 20), with [more]; and a shaft of radius 5 in the hole, with [shaft]. */
    private fun document(more: (Part) -> Part = { it }, shaft: (Part) -> Part = { it }): Document {
        val plate = Document().updatingPart(p1) { part ->
            more(
                part.adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "10 mm")).first
                    .adding(
                        "hole",
                        ExtrudeFeature(
                            ProfileDefinition.Circle("5 mm"),
                            "-20 mm",
                            origin = listOf("20 mm", "20 mm", "15 mm"),
                            operation = Operation.Cut(),
                        ),
                    ).first,
            )
        }
        val (two, pin) = plate.addingPart("Shaft")
        return two.updatingPart(pin) { part ->
            shaft(
                part.adding(
                    "shaft",
                    ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "30 mm", origin = listOf("20 mm", "20 mm", "-5 mm")),
                ).first,
            )
        }
    }

    private fun heldOn(document: Document) =
        AxisInference.heldOn(document, { Evaluator().evaluate(document.part(it)).bodies.values }, p1, p2, Vec3.Z)

    @Test
    fun aShaftOnlyInItsHoleIsFreeBothWays() {
        assertEquals(JointKind.CONCENTRIC, heldOn(document()))
    }

    @Test
    fun aShaftWhoseHeadRestsOnThePlateTurnsAsAHinge() {
        val headed =
            document(shaft = {
                it.adding(
                    "head",
                    ExtrudeFeature(ProfileDefinition.Circle("8 mm"), "5 mm", origin = listOf("20 mm", "20 mm", "10 mm")),
                ).first
            })
        assertEquals(JointKind.HINGE, heldOn(headed))
    }

    @Test
    fun aShaftWhoseKeyLiesAgainstAWallSlidesAsASlider() {
        val walled = document(
            more = {
                it.adding(
                    "wall",
                    ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "10 mm"), "10 mm", origin = listOf("30 mm", "15 mm", "10 mm")),
                ).first
            },
            shaft = {
                it.adding(
                    "key",
                    ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "4 mm"), "6 mm", origin = listOf("20 mm", "18 mm", "12 mm")),
                ).first
            },
        )
        assertEquals(JointKind.SLIDER, heldOn(walled))
    }
}
