package dittocad.code.kotlin

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.Conversion
import dittocad.model.document.Conversions
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A code feature that cuts, adds to or intersects with the bodies its script declares, as an extrusion does with its volume. */
class CodeOperationsTest {
    private val scripts = KotlinScripts()
    private val plate = BodyId("F1")

    /** Two cylinders of radius 5 mm through the 40 x 40 x 20 plate, one at (10, 10), one at (30, 30). */
    private val pins = "val r by param(5.mm)\n" +
        "volume(\"a\", cylinder(r, 30.mm).move(10.mm, 10.mm, -5.mm))\n" +
        "volume(\"b\", cylinder(r, 30.mm).move(30.mm, 30.mm, -5.mm))\n"

    private fun document(operation: Operation): Part = Part()
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first
        .adding("pins", CodeFeature(pins, operation)).first

    private fun evaluate(document: Part): Evaluation = Evaluator(scripts = scripts).evaluate(document).also {
        assertEquals(emptyList(), it.problems)
    }

    private fun volume(evaluation: Evaluation, body: BodyId) = MassProperties.of(evaluation.bodies.getValue(body)).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    private val plateVolume = 40.0 * 40.0 * 20.0
    private val pinsInPlate = 2 * PI * 25.0 * 20.0

    @Test
    fun aScriptRevolvesAsTheWindowDoesByPappus() {
        val source = "volume(\"ring\", revolve(rectangle(10.mm, 30.mm).at(10.mm, 0.mm), 360.deg))\n" +
            "volume(\"torus\", revolve(circle(5.mm).at(15.mm, 10.mm), 180.deg).move(100.mm, 0.mm, 0.mm))"
        val evaluation = evaluate(Part().adding("turned", CodeFeature(source)).first)
        assertNear(
            PI * (20.0 * 20.0 - 10.0 * 10.0) * 30.0,
            volume(evaluation, BodyId("F1/ring")),
            "the ring: area times the centroid's path",
        )
        assertNear(PI * PI * 15.0 * 25.0, volume(evaluation, BodyId("F1/torus")), "half a torus, π²·R·r²")
    }

    @Test
    fun aScriptPatternsAlongAndRoundAnAxisExactly() {
        val source = "volume(\"apart\", box(10.mm, 10.mm, 10.mm).pattern(4, along(X, 15.mm)))\n" +
            "volume(\"overlapping\", box(10.mm, 10.mm, 10.mm).pattern(4, along(Y, -5.mm)).move(0.mm, 0.mm, 50.mm))\n" +
            "volume(\"ring\", cylinder(2.mm, 10.mm).move(20.mm, 0.mm, 0.mm).pattern(6, around(Z, 360.deg)).move(0.mm, 0.mm, 100.mm))\n" +
            "volume(\"arc\", cylinder(2.mm, 10.mm).move(30.mm, 0.mm, 0.mm).pattern(3, around(Z, 90.deg).at(10.mm, 0.mm, 0.mm)))\n" +
            "volume(\"pins\", cylinder(3.mm, 10.mm).move(14.mm, 0.mm, 0.mm).pattern(12, around(Z, 360.deg).at(6.mm, 0.mm, 0.mm)))"
        val evaluation = evaluate(Part().adding("patterned", CodeFeature(source)).first)
        fun of(name: String) = evaluation.bodies.getValue(BodyId("F1/$name"))
        assertNear(4 * 1000.0, volume(evaluation, BodyId("F1/apart")), "four boxes apart")
        assertNear(25.0 * 10.0 * 10.0, volume(evaluation, BodyId("F1/overlapping")), "four boxes 5 mm apart make one 25 mm long")
        assertNear(6 * PI * 4.0 * 10.0, volume(evaluation, BodyId("F1/ring")), "six pins round a whole turn")
        assertNear(3 * PI * 4.0 * 10.0, volume(evaluation, BodyId("F1/arc")), "three pins over a quarter turn")
        val arc = of("arc").bounds
        assertNear(10.0 - 2.0, arc.min.x, "the last pin a quarter turn round (10, 0) lands at (10, 20)")
        assertNear(20.0 + 2.0, arc.max.y, "the last pin's far side")
        val pins = volume(evaluation, BodyId("F1/pins"))
        assertTrue(pins > PI * 9.0 * 10.0 && pins < 12 * PI * 9.0 * 10.0, "a ring of overlapping pins joins into one: $pins")
        val names = of("apart").faces.map { it.name.value }
        assertEquals(names.size, names.toSet().size, "every copy's faces have their own names: $names")
        assertTrue("F1/apart.pattern1.4.apart.box0.top" in names, "$names")
    }

    @Test
    fun aScriptMirrorsInAPlaneExactly() {
        val source = "val half by volume(box(10.mm, 10.mm, 10.mm).move(5.mm, 0.mm, 0.mm))\n" +
            "volume(\"image\", half.mirror(YZ))\n" +
            "volume(\"far\", half.mirror(YZ, 20.mm))\n" +
            "volume(\"both\", (box(10.mm, 10.mm, 10.mm) + box(10.mm, 10.mm, 10.mm).mirror(YZ)).move(0.mm, 50.mm, 0.mm))\n" +
            "volume(\"bowl\", revolve(rectangle(10.mm, 5.mm).at(5.mm, 0.mm), 360.deg).mirror(XZ, 30.mm))"
        val evaluation = evaluate(Part().adding("mirrored", CodeFeature(source)).first)
        fun bounds(name: String) = evaluation.bodies.getValue(BodyId("F1/$name")).bounds
        assertNear(1000.0, volume(evaluation, BodyId("F1/image")), "a reflection keeps its volume, outward")
        assertNear(-15.0, bounds("image").min.x, "reflected in the YZ plane")
        assertNear(-5.0, bounds("image").max.x, "reflected in the YZ plane")
        assertNear(25.0, bounds("far").min.x, "in the plane 20 mm along X")
        assertNear(2000.0, volume(evaluation, BodyId("F1/both")), "a box and its image, meeting at the plane, join")
        assertNear(PI * (15.0 * 15.0 - 5.0 * 5.0) * 5.0, volume(evaluation, BodyId("F1/bowl")), "a turned ring reflected")
        assertNear(55.0, bounds("bowl").min.y, "the ring's 0 to 5 mm reflected in y = 30 mm")
    }

    @Test
    fun aScriptCutsASolidWithAPlaneKeepingOneSideExactly() {
        val source = "volume(\"low\", box(10.mm, 10.mm, 10.mm).cut(XY, 4.mm))\n" +
            "volume(\"high\", box(10.mm, 10.mm, 10.mm).cut(-XY, 4.mm).move(20.mm, 0.mm, 0.mm))\n" +
            "volume(\"half\", cylinder(5.mm, 10.mm).cut(YZ).move(40.mm, 0.mm, 0.mm))\n" +
            "volume(\"side\", box(10.mm, 10.mm, 10.mm).cut(-XZ, 3.mm).move(60.mm, 0.mm, 0.mm))"
        val evaluation = evaluate(Part().adding("cut", CodeFeature(source)).first)
        assertNear(400.0, volume(evaluation, BodyId("F1/low")), "below z = 4 kept")
        assertNear(600.0, volume(evaluation, BodyId("F1/high")), "-XY keeps above z = 4")
        assertNear(PI * 25.0 * 10.0 / 2, volume(evaluation, BodyId("F1/half")), "a cylinder halved by the YZ plane")
        assertNear(700.0, volume(evaluation, BodyId("F1/side")), "-XZ keeps beyond y = 3")
        val faces = evaluation.bodies.getValue(BodyId("F1/low")).faces.map { it.name.value }
        assertTrue(faces.any { it.startsWith("F1/low.cut1.") }, "the cut face is named after the cut: $faces")
        val gone = Part().adding("gone", CodeFeature("volume(\"b\", box(1.mm, 1.mm, 1.mm).cut(-XY, 2.mm))")).first
        val problem = Evaluator(scripts = scripts).evaluate(gone).problems.single()
        assertTrue("leaves nothing" in problem.message, problem.message)
    }

    @Test
    fun aScriptThatMakesANewBodyStillMakesItsOwnBodies() {
        val evaluation = evaluate(document(Operation.NewBody))
        assertEquals(setOf(plate, BodyId("F2/a"), BodyId("F2/b")), evaluation.bodies.keys)
        assertNear(plateVolume, volume(evaluation, plate), "the plate untouched")
    }

    @Test
    fun aScriptThatCutsRemovesAllItsBodiesFromItsTargetsAndMakesNone() {
        val evaluation = evaluate(document(Operation.Cut()))
        assertEquals(setOf(plate), evaluation.bodies.keys)
        assertNear(plateVolume - pinsInPlate, volume(evaluation, plate), "the plate less both pins")
        assertEquals(listOf(plate), assertIs<FeatureOutcome.Done>(evaluation.outcomes[FeatureId("F2")]).modified)
        assertTrue(FeatureId("F2") in evaluation.tools, "the script's volume stays part of the feature")
        assertEquals(setOf("r"), evaluation.parameters.declaredByCode.getValue(FeatureId("F2")).keys, "its parameters are still declared")
    }

    @Test
    fun aScriptThatAddsOrIntersectsActsWithAllItsBodiesAsOneVolume() {
        val added = evaluate(document(Operation.Add()))
        assertEquals(setOf(plate), added.bodies.keys)
        assertNear(plateVolume + 2 * PI * 25.0 * 10.0, volume(added, plate), "the plate with both pins standing out 5 mm each way")
        val intersected = evaluate(document(Operation.Intersect()))
        assertNear(pinsInPlate, volume(intersected, plate), "the plate keeps only the pins within it")
    }

    @Test
    fun aScriptThatAddsAndMeetsNothingIsAVolumeOfItsOwn() {
        val away = "volume(\"a\", cylinder(5.mm, 10.mm).move(10.mm, 10.mm, 100.mm))\n" +
            "volume(\"b\", cylinder(5.mm, 10.mm).move(30.mm, 30.mm, 100.mm))\n"
        val document = Part()
            .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first
            .adding("pins", CodeFeature(away, Operation.Add())).first
        val evaluation = evaluate(document)
        assertEquals(setOf(plate, BodyId("F2")), evaluation.bodies.keys, "the plate as it was, and the script's volume")
        assertNear(2 * PI * 25.0 * 10.0, volume(evaluation, BodyId("F2")), "both pins, as one volume of its own")
        assertNear(plateVolume, volume(evaluation, plate), "the plate untouched")
    }

    /** A script's last expression is its result, an implicit return, with no named value to check. */
    @Test
    fun aScriptsLastExpressionIsItsVolumeAsALambdasIs() {
        listOf(
            "volume(cylinder(5.mm, 30.mm).move(10.mm, 10.mm, -5.mm))",
            "val r by param(5.mm)\ncylinder(r, 30.mm).move(10.mm, 10.mm, -5.mm)\n",
        ).forEach { source ->
            val document = Part()
                .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first
                .adding("hole", CodeFeature(source, Operation.Cut())).first
            assertNear(plateVolume - pinsInPlate / 2, volume(evaluate(document), plate), "cut by the last expression of $source")
        }
    }

    @Test
    fun aScriptThatCutsAndDeclaresNoBodySaysSo() {
        val document = document(Operation.Cut()).updating(FeatureId("F2")) {
            it.copy(definition = CodeFeature("val r by param(5.mm)\n", Operation.Cut()))
        }
        val evaluation = Evaluator(scripts = scripts).evaluate(document)
        val problem = assertIs<FeatureOutcome.Failed>(evaluation.outcomes[FeatureId("F2")]).problem
        assertTrue("makes no volume" in problem.message, problem.message)
        assertEquals(
            "val r by param(5.mm)",
            problem.source?.let {
                "val r by param(5.mm)\n".substring(it.start, it.end)
            },
            "at its last line",
        )
        assertNull(problem.edit, "no fix is offered where none is known to make a volume")
    }

    /** Report 605: a script ending with a value it named is offered the fix. */
    @Test
    fun aScriptEndingWithANamedVolumeIsOfferedToEndWithItsName() {
        val source = "val pin = cylinder(5.mm, 30.mm).move(10.mm, 10.mm, -5.mm)\n"
        val document = document(Operation.Cut()).updating(FeatureId("F2")) { it.copy(definition = CodeFeature(source, Operation.Cut())) }
        val problem = assertIs<FeatureOutcome.Failed>(Evaluator(scripts = scripts).evaluate(document).outcomes[FeatureId("F2")]).problem
        val edit = assertNotNull(problem.edit, "the fix is offered")
        assertEquals("End it with pin", edit.says)
        val fixed = document.updating(FeatureId("F2")) { it.copy(definition = CodeFeature(edit.applied(source), Operation.Cut())) }
        assertIs<FeatureOutcome.Done>(Evaluator(scripts = scripts).evaluate(fixed).outcomes[FeatureId("F2")], "the fix makes the cut")
    }

    @Test
    fun aTargetKeptInIsSavedAndConvertedWithTheScriptsOperation() {
        val listed = Operation.Cut(TargetScope(include = listOf(plate)))
        val document = document(listed)
        assertEquals(document, DocumentFormat.decode(DocumentFormat.encode(Document.of(document))).parts.single())
        val cutting = ExtrudeFeature(
            ProfileDefinition.Circle("5 mm"),
            "30 mm",
            origin = listOf("10 mm", "10 mm", "-5 mm"),
            operation = listed,
        )
        val drill = Part().adding("drill", cutting).first.feature(FeatureId("F1"))
        val code = assertIs<Conversion.Converted>(Conversions(scripts).toCode(drill)).definition
        assertEquals(listed, assertIs<CodeFeature>(code).operation)
        val back = assertIs<Conversion.Converted>(Conversions(scripts).toVisual(code, emptyMap())).definition
        assertEquals(listed, back.operation)
    }
}
