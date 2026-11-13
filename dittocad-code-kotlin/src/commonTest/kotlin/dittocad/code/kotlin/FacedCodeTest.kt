package dittocad.code.kotlin

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureConversion
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.converting
import dittocad.model.evaluation.Evaluator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A press-pull, an extrusion from a picked face, as code: `extrude(base, 5.mm)` sweeps the face bound to `base` where
 * it lies, follows it as the model changes, and converts to and from the visual press-pull, what reads its faces
 * following.
 */
class FacedCodeTest {
    private val scripts = KotlinScripts()

    private val pull = FeatureId("F2")

    private fun part(
        pull: ExtrudeFeature =
            ExtrudeFeature(ProfileDefinition.Face(FaceLink(BodyId("F1"), "F1.top")), "5 mm", operation = Operation.Add()),
    ) = Part().withParameter("h", "10 mm")
        .adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "h")).first
        .adding("pull", pull).first
        .adding("round", BlendFeature(emptyList(), "1 mm", faces = listOf(FaceReference("F2.top")))).first

    private fun volumeOf(part: Part): Double {
        val evaluation = Evaluator(scripts = scripts).evaluate(part)
        assertEquals(emptyList(), evaluation.problems)
        return evaluation.bodies.values.sumOf { MassProperties.of(it).volume }
    }

    private fun converted(part: Part): Part {
        val values = Evaluator(scripts = scripts).evaluate(part).parameters.inScope
        return assertIs<FeatureConversion.Done>(part.converting(pull, scripts, values)).part
    }

    @Test
    fun aPressPullConvertsToCodeThatFollowsItsFaceAndBack() {
        val visual = part()
        val code = converted(visual)
        val definition = assertIs<CodeFeature>(code.feature(pull).definition)
        assertEquals("val base by face()\nval pull by volume(extrude(base, 5.mm))\n", definition.source)
        assertEquals(mapOf("base" to FaceLink(BodyId("F1"), "F1.top")), definition.inputs)
        assertEquals(listOf(FaceReference("F2/pull.extrude0.top")), (code.feature(FeatureId("F3")).definition as BlendFeature).faces)
        assertNear(volumeOf(visual), volumeOf(code))
        assertNear(volumeOf(visual.withParameter("h", "14 mm")), volumeOf(code.withParameter("h", "14 mm")))
        assertEquals(visual, converted(code), "converting back gives the part as it was")
    }

    @Test
    fun aScriptThatReadsWhereAFaceLiesStaysCode() {
        val source = "val wall by face()\nval peg by volume(cylinder(2.mm, 5.mm).move(0.mm, 0.mm, wall.z))\n"
        val scripted = part().adding("peg", CodeFeature(source, inputs = mapOf("wall" to FaceLink(BodyId("F1"), "F1.top")))).first
        assertIs<FeatureConversion.Refused>(scripted.converting(FeatureId("F4"), scripts, mapOf()))
    }

    private fun assertNear(expected: Double, actual: Double) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "expected $expected, got $actual")
}
