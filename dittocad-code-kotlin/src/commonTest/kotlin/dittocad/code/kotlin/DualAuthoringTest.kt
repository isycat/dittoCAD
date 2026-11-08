package dittocad.code.kotlin

import dittocad.code.Checked
import dittocad.code.ControlId
import dittocad.code.ControlValue
import dittocad.code.Diagnostic
import dittocad.code.Script
import dittocad.code.Size
import dittocad.code.controlDriving
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Conversion
import dittocad.model.document.Conversions
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** One model edited through Kotlin scripts and through visual controls at once, with and without a conversion between them. */
class DualAuthoringTest {
    private val scripts = KotlinScripts()

    private val program = "val size = param(\"size\", 20.mm)\nbody(\"block\", box(size, size, size))"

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

    private fun evaluator() = Evaluator(scripts = scripts)

    private fun sourceOf(document: Document) = (document.feature(FeatureId("F1")).definition as FeatureDefinition.Code).source

    private fun withSource(document: Document, source: String) =
        document.updating(FeatureId("F1")) { it.copy(definition = FeatureDefinition.Code(source)) }

    private fun volume(document: Document, body: String = "F1/block") =
        MassProperties.of(evaluator().evaluate(document).bodies.getValue(BodyId(body))).volume

    @Test
    fun aVisualCutAppliesToACodeBodyAndFollowsCodeEdits() {
        val document = document()
        val evaluation = evaluator().evaluate(document)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        assertEquals(listOf(BodyId("F1/block")), evaluation.targetsOf(FeatureId("F2"))!!.targets)
        assertNear(8000.0 - PI * 16.0 * 20.0, volume(document))
        val edited = withSource(document, accepted(scripts.withControl(sourceOf(document), ControlId("size"), value("30 mm"))))
        assertEquals("val size = param(\"size\", 30.mm)\nbody(\"block\", box(size, size, size))", sourceOf(edited))
        val after = evaluator().evaluate(edited)
        assertEquals(listOf(BodyId("F1/block")), after.targetsOf(FeatureId("F2"))!!.targets)
        assertNear(27000.0 - PI * 16.0 * 25.0, volume(edited))
        assertTrue(after.bodies.getValue(BodyId("F1/block")).faceNamed(FaceName("F1/block.box0.bottom")) != null)
    }

    @Test
    fun draggingAFaceOfACodeBodyEditsTheParameterThatDrivesIt() {
        val height = assertNotNull(accepted(scripts.run(program, emptyMap())).controlDriving("block.box0", Size.HEIGHT))
        assertEquals(ControlId("size"), height.id)
        assertEquals("20 mm", height.value.toString())
        val dragged = accepted(scripts.withControl(program, height.id, value("25 mm")))
        assertEquals("val size = param(\"size\", 25.mm)\nbody(\"block\", box(size, size, size))", dragged)
    }

    @Test
    fun aScriptWithALoopHasNoVisualFormButStaysEditableThroughBoth() {
        val looped = """
            val pitch = param("pitch", 12.mm)
            body("comb", union((0 until 4).map { i -> box(8.mm, 30.mm, 10.mm).move(pitch * i, 0.mm, 0.mm) }))
        """.trimIndent()
        assertIs<Conversion.NotConvertible>(Conversions(scripts).toVisual(FeatureDefinition.Code(looped), emptyMap()))
        val controls = accepted(scripts.run(looped, emptyMap())).controls
        assertEquals(
            listOf("pitch", "comb#0", "comb#1", "comb#2", "comb#3", "comb#4", "comb#5", "comb#6"),
            controls.map { it.id.value },
        )
        assertEquals("comb box.width", controls[3].label)
        val document = document(looped).updating(FeatureId("F2")) { feature ->
            val extrude = feature.definition as FeatureDefinition.Extrude
            feature.copy(definition = extrude.copy(origin = listOf("4 mm", "15 mm", "25 mm")))
        }
        val evaluation = evaluator().evaluate(document)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        assertNear(4 * 2400.0 - PI * 16.0 * 10.0, volume(document, "F1/comb"))
        val wider = withSource(document, accepted(scripts.withControl(looped, controls[3].id, value("12 mm"))))
        assertNear(30.0 * 10.0 * (12.0 * 3 + 12.0) - PI * 16.0 * 10.0, volume(wider, "F1/comb"), "touching teeth merge into one solid")
    }

    @Test
    fun anExtrusionConvertsToCodeAndBackUnchanged() {
        val extrude = FeatureDefinition.Extrude(ProfileDefinition.Rectangle("w", "40 mm"), "h / 2", origin = listOf("5 mm", "0 mm", "w"))
        val (document, id) = Document().withParameter("w", "30 mm").withParameter("h", "8 mm").adding("plate", extrude)
        val parameters = evaluator().evaluate(document).parameters.document
        val code = assertIs<Conversion.Converted>(Conversions(scripts).toCode(document.feature(id), parameters)).definition
        assertEquals(FeatureDefinition.Code("body(\"plate\", box(w, 40.mm, h / 2).move(5.mm, 0.mm, w))\n"), code)
        val back = assertIs<Conversion.Converted>(Conversions(scripts).toVisual(code as FeatureDefinition.Code, parameters))
        assertEquals(extrude, back.definition)
        val visual = evaluator().evaluate(document).bodies.getValue(BodyId("F1"))
        val coded = evaluator().evaluate(document.updating(id) { it.copy(definition = code) }).bodies.getValue(BodyId("F1/plate"))
        assertNear(MassProperties.of(visual).volume, MassProperties.of(coded).volume)
    }

    @Test
    fun editingOneBodyOfAScriptRebuildsOnlyThatBody() {
        val source = "body(\"a\", box(10.mm, 10.mm, 10.mm))\nbody(\"b\", cylinder(5.mm, 20.mm).move(30.mm, 0.mm, 0.mm))\n"
        val document = Document().adding("parts", FeatureDefinition.Code(source)).first
        val evaluator = evaluator()
        evaluator.evaluate(document)
        assertEquals(3, evaluator.instructionsBuilt, "a's box, b's cylinder and b's move")
        evaluator.evaluate(withSource(document, source.replace("20.mm", "25.mm")))
        assertEquals(5, evaluator.instructionsBuilt, "only b's cylinder and its move are built again")
        evaluator.evaluate(withSource(document, source.replace("20.mm", "25.mm")))
        assertEquals(5, evaluator.instructionsBuilt, "an unchanged script builds nothing")
    }

    @Test
    fun scriptsSubtractAndIntersectSolids() {
        val source = """
            body("cut", box(20.mm, 20.mm, 20.mm).subtract(box(10.mm, 10.mm, 30.mm).move(5.mm, 5.mm, -5.mm)))
            body("shared", intersect(box(20.mm, 20.mm, 20.mm), box(20.mm, 20.mm, 20.mm).move(10.mm, 10.mm, 10.mm)))
        """.trimIndent()
        val document = Document().adding("parts", FeatureDefinition.Code(source)).first
        assertNear(6000.0, volume(document, "F1/cut"))
        assertNear(1000.0, volume(document, "F1/shared"))
    }

    private fun value(text: String) = assertNotNull(ControlValue.parse(text))

    private fun assertNear(expected: Double, actual: Double, what: String = "") {
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what expected $expected, got $actual")
    }
}

internal fun <T> accepted(checked: Checked<T>): T = when (checked) {
    is Checked.Accepted -> checked.value
    is Checked.Rejected -> error("rejected: ${checked.diagnostics}")
}

internal fun rejected(checked: Checked<Script>): Diagnostic = assertIs<Checked.Rejected>(checked).diagnostics.single()
