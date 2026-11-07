package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.FaceName
import dittocad.model.code.CodeMemo
import dittocad.model.code.Interpreter
import dittocad.model.code.controlDriving
import dittocad.model.code.controlsOf
import dittocad.model.code.parseProgram
import dittocad.model.code.withControl
import dittocad.model.document.BodyId
import dittocad.model.document.Conversion
import dittocad.model.document.Conversions
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.units.Quantity
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** One model edited through code and through visual controls at once, with and without a conversion between them. */
class DualAuthoringTest {
    private val program = """
        param size = 20 mm
        body block = box(size, size, size)
    """.trimIndent()

    /** A code-defined block with a visual cut attached to it. */
    private fun document(source: String = program): Document {
        val (withCode, code) = Document().adding("block", FeatureDefinition.Code(source))
        val cut = FeatureDefinition.Extrude(
            ProfileDefinition.Circle("4 mm"),
            "-30 mm",
            origin = listOf("10 mm", "10 mm", "25 mm"),
            operation = ExtrudeOperation.Cut(),
        )
        check(code == FeatureId("F1"))
        return withCode.adding("drill", cut).first
    }

    private fun sourceOf(document: Document) =
        (document.feature(FeatureId("F1")).definition as FeatureDefinition.Code).source

    private fun withSource(document: Document, source: String) =
        document.updating(FeatureId("F1")) { it.copy(definition = FeatureDefinition.Code(source)) }

    private fun volume(document: Document) =
        MassProperties.of(Evaluator().evaluate(document).bodies.getValue(BodyId("F1/block"))).volume

    @Test
    fun aVisualCutAppliesToACodeBodyAndFollowsCodeEdits() {
        val document = document()
        val evaluation = Evaluator().evaluate(document)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        assertEquals(listOf(BodyId("F1/block")), evaluation.targetsOf(FeatureId("F2"))!!.targets)
        assertNear(8000.0 - PI * 16.0 * 20.0, volume(document))
        val program = parseProgram(sourceOf(document))
        val edited = withSource(document, program.withControl("size", Quantity.length(30.0)))
        assertEquals("param size = 30 mm\nbody block = box(size, size, size)", sourceOf(edited))
        val after = Evaluator().evaluate(edited)
        assertEquals(listOf(BodyId("F1/block")), after.targetsOf(FeatureId("F2"))!!.targets)
        assertNear(27000.0 - PI * 16.0 * 25.0, volume(edited))
        assertTrue(after.bodies.getValue(BodyId("F1/block")).faceNamed(FaceName("F1/block.box0.bottom")) != null)
    }

    @Test
    fun draggingAFaceOfACodeBodyEditsTheParameterThatDrivesIt() {
        val program = parseProgram(program)
        val height = assertNotNull(program.controlDriving("block", "box", 0, "height"))
        assertEquals("size", height.id)
        val dragged = program.withControl(height.id, height.value + Quantity.length(5.0))
        assertEquals("param size = 25 mm\nbody block = box(size, size, size)", dragged)
    }

    @Test
    fun aProgramWithALoopHasNoVisualFormButStaysEditableThroughBoth() {
        val looped = """
            param pitch = 12 mm
            body comb = union(for i in 0 until 4 { move(box(8 mm, 30 mm, 10 mm), pitch * i, 0 mm, 0 mm) })
        """.trimIndent()
        val conversion = Conversions.toVisual(FeatureDefinition.Code(looped))
        assertIs<Conversion.NotConvertible>(conversion)
        val controls = controlsOf(parseProgram(looped))
        assertEquals(
            listOf("pitch", "comb#0", "comb#1", "comb#2", "comb#3", "comb#4", "comb#5", "comb#6"),
            controls.map {
                it.id
            },
        )
        assertEquals("comb box.width", controls[3].label)
        val document = document(looped).updating(FeatureId("F2")) { feature ->
            val extrude = feature.definition as FeatureDefinition.Extrude
            feature.copy(definition = extrude.copy(origin = listOf("4 mm", "15 mm", "25 mm")))
        }
        val evaluation = Evaluator().evaluate(document)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        val comb = evaluation.bodies.getValue(BodyId("F1/comb"))
        assertNear(4 * 2400.0 - PI * 16.0 * 10.0, MassProperties.of(comb).volume)
        val wider = withSource(document, parseProgram(looped).withControl(controls[3].id, Quantity.length(12.0)))
        val widened = Evaluator().evaluate(wider).bodies.getValue(BodyId("F1/comb"))
        assertNear(
            30.0 * 10.0 * (12.0 * 3 + 12.0) - PI * 16.0 * 10.0,
            MassProperties.of(widened).volume,
            "touching teeth merge into one solid",
        )
    }

    @Test
    fun anExtrusionConvertsToCodeAndBackUnchanged() {
        val extrude = FeatureDefinition.Extrude(
            ProfileDefinition.Rectangle("w", "40 mm"),
            "h / 2",
            origin = listOf("5 mm", "0 mm", "w"),
        )
        val (document, id) = Document().withParameter("w", "30 mm").withParameter("h", "8 mm").adding("plate", extrude)
        val code = assertIs<Conversion.Converted>(Conversions.toCode(document.feature(id))).definition
        assertEquals(FeatureDefinition.Code("body plate = move(box(w, 40 mm, h / 2), 5 mm, 0 mm, w)\n"), code)
        val back = assertIs<Conversion.Converted>(Conversions.toVisual(code as FeatureDefinition.Code))
        assertEquals(extrude, back.definition)
        val visual = Evaluator().evaluate(document).bodies.getValue(BodyId("F1"))
        val coded = Evaluator().evaluate(
            document.updating(id) {
                it.copy(definition = code)
            },
        ).bodies.getValue(BodyId("F1/plate"))
        assertNear(MassProperties.of(visual).volume, MassProperties.of(coded).volume)
    }

    @Test
    fun editingOneBodyOfAProgramRecomputesOnlyThatBody() {
        val source = "body a = box(10 mm, 10 mm, 10 mm)\nbody b = move(cylinder(5 mm, 20 mm), 30 mm, 0 mm, 0 mm)\n"
        val memo = CodeMemo()
        Interpreter("F1", memo = memo).run(parseProgram(source))
        assertEquals(2, memo.misses)
        Interpreter("F1", memo = memo).run(parseProgram(source.replace("20 mm", "25 mm")))
        assertEquals(1, memo.hits)
        assertEquals(3, memo.misses)
    }

    @Test
    fun typeErrorsNameTheArgumentAndWhereItIs() {
        val source = "body b = box(10 mm, 10 deg, 5 mm)"
        val result = Interpreter("F1").run(parseProgram(source))
        val diagnostic = assertNotNull(result.diagnostic)
        assertEquals("'box' expects a length for 'depth' but got an angle (0.174532925)", diagnostic.message)
        assertEquals("10 deg", source.substring(diagnostic.span.start, diagnostic.span.end))
    }

    @Test
    fun aRunawayProgramStopsWithADiagnostic() {
        val source = "fun f(n) = f(n + 1)\nlet x = f(0)"
        val result = Interpreter("F1", maxSteps = 10_000).run(parseProgram(source))
        assertTrue(result.diagnostic!!.message.contains("deeper than") || result.diagnostic!!.message.contains("steps"))
    }

    private fun assertNear(expected: Double, actual: Double, what: String = "") {
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what expected $expected, got $actual")
    }
}
