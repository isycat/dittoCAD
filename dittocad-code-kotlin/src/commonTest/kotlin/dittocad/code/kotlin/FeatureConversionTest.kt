package dittocad.code.kotlin

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureConversion
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.document.converting
import dittocad.model.evaluation.Evaluator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A feature of a part converted between its visual and its code form: the part makes the same solid, what reads its
 * faces and its volume reads the same ones under their new names, and converting back gives the part as it was.
 */
class FeatureConversionTest {
    private val scripts = KotlinScripts()

    private val plate = FeatureId("F1")

    /** A plate whose top a press-pull lifts, and a hole cut in it that lists it as its target. */
    private val part: Part = Part().withParameter("w", "30 mm")
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("w", "20 mm"), "10 mm")).first
        .adding("lift", FaceMoveFeature(FaceReference("F1.top"), "5 mm")).first
        .adding(
            "hole",
            ExtrudeFeature(
                ProfileDefinition.Circle("4 mm"),
                "-30 mm",
                origin = listOf("10 mm", "10 mm", "25 mm"),
                operation = Operation.Cut(TargetScope(TargetMode.LISTED, include = listOf(BodyId("F1")))),
            ),
        ).first

    private fun volumeOf(part: Part): Double {
        val evaluation = Evaluator(scripts = scripts).evaluate(part)
        assertEquals(emptyList(), evaluation.problems)
        return evaluation.bodies.values.sumOf { MassProperties.of(it).volume }
    }

    private fun converted(part: Part, feature: FeatureId = plate): Part {
        val values = Evaluator(scripts = scripts).evaluate(part).parameters.inScope
        return assertIs<FeatureConversion.Done>(part.converting(feature, scripts, values)).part
    }

    @Test
    fun aConvertedFeatureMakesTheSameSolidAndWhatReadsItFollows() {
        val code = converted(part)
        assertEquals(CodeFeature("val plate by volume(box(w, 20.mm, 10.mm))\n"), code.feature(plate).definition)
        assertEquals(FaceReference("F1/plate.box0.top"), (code.feature(FeatureId("F2")).definition as FaceMoveFeature).face)
        val cut = (code.feature(FeatureId("F3")).definition as ExtrudeFeature).operation as Operation.Cut
        assertEquals(listOf(BodyId("F1/plate")), cut.targets.include)
        val expected = 30.0 * 20.0 * 15.0 - PI * 16.0 * 15.0
        assertNear(expected, volumeOf(part))
        assertNear(expected, volumeOf(code))
    }

    @Test
    fun convertingBackGivesThePartAsItWas() = assertEquals(part, converted(converted(part)))

    @Test
    fun aScriptsParametersJoinThePartsAsItBecomesVisual() {
        val source = "val size by param(12.mm)\nval block by volume(box(size, size, 5.mm))\n"
        val (scripted, id) = Part().adding("block", CodeFeature(source))
        val visual = converted(scripted, id)
        assertEquals("12 mm", visual.parameters.single { it.name == "size" }.expression)
        assertEquals(ExtrudeFeature(ProfileDefinition.Rectangle("size", "size"), "5 mm"), visual.feature(id).definition)
        val colliding = scripted.withParameter("size", "3 mm")
        val values = Evaluator(scripts = scripts).evaluate(colliding).parameters.inScope
        assertIs<FeatureConversion.Refused>(colliding.converting(id, scripts, values))
    }

    @Test
    fun aScriptThatIsNoSingleExtrusionStaysCodeAndSaysWhy() {
        val pair = "volume(\"a\", box(1.mm, 1.mm, 1.mm))\nvolume(\"b\", box(1.mm, 1.mm, 1.mm))"
        val (scripted, id) = Part().adding("pair", CodeFeature(pair))
        val refused = assertIs<FeatureConversion.Refused>(scripted.converting(id, scripts, emptyMap()))
        assertTrue("2 volumes" in refused.reason, refused.reason)
    }

    @Test
    fun aPrismConvertsToCodeAndBackWithItsAngle() {
        val prism = Part().adding("nut", ExtrudeFeature(ProfileDefinition.Polygon("10 mm", "6", "15 deg"), "8 mm")).first
        val code = converted(prism)
        assertEquals(CodeFeature("val nut by volume(prism(10.mm, 6, 8.mm, 15.deg))\n"), code.feature(plate).definition)
        val hexagon = 6 * kotlin.math.sqrt(3.0) / 4 * 100 * 8
        assertNear(hexagon, volumeOf(prism))
        assertNear(hexagon, volumeOf(code))
        assertEquals(prism, converted(code))
    }

    @Test
    fun aPrismNoLongerRegularConvertsToCodeAndBackWithItsWalls() {
        val walls = listOf("1 mm") + List(5) { "0 mm" }
        val prism = Part().adding("nut", ExtrudeFeature(ProfileDefinition.Polygon("10 mm", "6", "15 deg", walls), "8 mm")).first
        val code = converted(prism)
        assertEquals(
            CodeFeature("val nut by volume(prism(10.mm, 6, 8.mm, 15.deg, 1.mm, 0.mm, 0.mm, 0.mm, 0.mm, 0.mm))\n"),
            code.feature(plate).definition,
        )
        // One wall 1 mm out: a strip as long as the side, less the two corners where its neighbours close in.
        val grown = (6 * kotlin.math.sqrt(3.0) / 4 * 100 + 10 - 1 / kotlin.math.sqrt(3.0)) * 8
        assertNear(grown, volumeOf(prism))
        assertNear(grown, volumeOf(code))
        assertEquals(prism, converted(code))
    }

    private fun assertNear(expected: Double, actual: Double) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "expected $expected, got $actual")
}
