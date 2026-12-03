package dittocad.code.kotlin

import dittocad.code.Checked
import dittocad.code.ControlId
import dittocad.code.ControlValue
import dittocad.code.Diagnostic
import dittocad.code.Script
import dittocad.code.Size
import dittocad.code.driving
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.Conversion
import dittocad.model.document.Conversions
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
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

    private val program = "val size by param(20.mm)\nvolume(\"block\", box(size, size, size))"

    /** A code-defined block with a visual cut attached to it. */
    private fun document(source: String = program): Part {
        val (withCode, code) = Part().adding("block", CodeFeature(source))
        val cut = ExtrudeFeature(
            ProfileDefinition.Circle("4 mm"),
            "-30 mm",
            origin = listOf("10 mm", "10 mm", "25 mm"),
            operation = Operation.Cut(),
        )
        check(code == FeatureId("F1"))
        return withCode.adding("drill", cut).first
    }

    private fun evaluator() = Evaluator(scripts = scripts)

    private fun sourceOf(document: Part) = (document.feature(FeatureId("F1")).definition as CodeFeature).source

    private fun withSource(document: Part, source: String) =
        document.updating(FeatureId("F1")) { it.copy(definition = CodeFeature(source)) }

    private fun volume(document: Part, body: String = "F1/block") =
        MassProperties.of(evaluator().evaluate(document).solids.getValue(BodyId(body))).volume

    @Test
    fun aVisualCutAppliesToACodeBodyAndFollowsCodeEdits() {
        val document = document()
        val evaluation = evaluator().evaluate(document)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        assertEquals(listOf(BodyId("F1/block")), evaluation.targetsOf(FeatureId("F2"))!!.targets)
        assertNear(8000.0 - PI * 16.0 * 20.0, volume(document))
        val edited = withSource(document, accepted(scripts.withControl(sourceOf(document), ControlId("size"), value("30 mm"))))
        assertEquals("val size by param(30.mm)\nvolume(\"block\", box(size, size, size))", sourceOf(edited))
        val after = evaluator().evaluate(edited)
        assertEquals(listOf(BodyId("F1/block")), after.targetsOf(FeatureId("F2"))!!.targets)
        assertNear(27000.0 - PI * 16.0 * 25.0, volume(edited))
        assertTrue(after.solids.getValue(BodyId("F1/block")).faceNamed(FaceName("F1/block.box0.bottom")) != null)
    }

    @Test
    fun draggingAFaceOfACodeBodyEditsTheParameterThatDrivesIt() {
        val height = assertNotNull(accepted(scripts.run(program, emptyMap())).driving("block.box0", Size.HEIGHT)?.control)
        assertEquals(ControlId("size"), height.id)
        assertEquals("20 mm", height.value.toString())
        val dragged = accepted(scripts.withControl(program, height.id, value("25 mm")))
        assertEquals("val size by param(25.mm)\nvolume(\"block\", box(size, size, size))", dragged)
    }

    @Test
    fun aScriptWithALoopHasNoVisualFormButStaysEditableThroughBoth() {
        val looped = """
            val pitch = param("pitch", 12.mm)
            volume("comb", union((0 until 4).map { i -> box(8.mm, 30.mm, 10.mm).move(pitch * i, 0.mm, 0.mm) }))
        """.trimIndent()
        assertIs<Conversion.NotConvertible>(Conversions(scripts).toVisual(CodeFeature(looped), emptyMap()))
        val controls = accepted(scripts.run(looped, emptyMap())).controls
        assertEquals(
            listOf("pitch", "comb#0", "comb#1", "comb#2", "comb#3", "comb#4", "comb#5", "comb#6"),
            controls.map { it.id.value },
        )
        assertEquals("comb box.width", controls[3].label)
        val document = document(looped).updating(FeatureId("F2")) { feature ->
            val extrude = feature.definition as ExtrudeFeature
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
        val extrude = ExtrudeFeature(ProfileDefinition.Rectangle("w", "40 mm"), "h / 2", origin = listOf("5 mm", "0 mm", "w"))
        val (document, id) = Part().withParameter("w", "30 mm").withParameter("h", "8 mm").adding("plate", extrude)
        val parameters = evaluator().evaluate(document).parameters.inScope
        val code = assertIs<Conversion.Converted>(Conversions(scripts).toCode(document.feature(id))).definition
        assertEquals(CodeFeature("val plate by volume(box(w, 40.mm, h / 2).move(5.mm, 0.mm, w))\n"), code)
        val back = assertIs<Conversion.Converted>(Conversions(scripts).toVisual(code as CodeFeature, parameters))
        assertEquals(extrude, back.definition)
        val visual = evaluator().evaluate(document).solids.getValue(BodyId("F1"))
        val coded = evaluator().evaluate(document.updating(id) { it.copy(definition = code) }).solids.getValue(BodyId("F1/plate"))
        assertNear(MassProperties.of(visual).volume, MassProperties.of(coded).volume)
    }

    /**
     * [extrude] converted to code is [source], which converts back to [extrude]; both make the same solid, by its
     * volume and its box.
     */
    private fun convertsBothWays(extrude: ExtrudeFeature, source: String) {
        val (document, id) = Part().adding("plate", extrude)
        val code = assertIs<CodeFeature>(assertIs<Conversion.Converted>(Conversions(scripts).toCode(document.feature(id))).definition)
        assertEquals(source, code.source)
        assertEquals(extrude, assertIs<Conversion.Converted>(Conversions(scripts).toVisual(code, emptyMap())).definition)
        val visual = evaluator().evaluate(document).solids.getValue(BodyId("F1"))
        val coded = evaluator().evaluate(document.updating(id) { it.copy(definition = code) }).solids.getValue(BodyId("F1/plate"))
        assertNear(MassProperties.of(visual).volume, MassProperties.of(coded).volume)
        assertEquals(visual.bounds, coded.bounds)
    }

    @Test
    fun anExtrusionOnTheXzPlaneConvertsBothWays() = convertsBothWays(
        ExtrudeFeature(ProfileDefinition.Rectangle("30 mm", "20 mm"), "10 mm", SketchPlane.XZ, listOf("5 mm", "0 mm", "0 mm")),
        "val plate by volume(box(30.mm, 20.mm, 10.mm).on(XZ).move(5.mm, 0.mm, 0.mm))\n",
    )

    @Test
    fun anExtrusionOnTheYzPlaneConvertsBothWays() = convertsBothWays(
        ExtrudeFeature(ProfileDefinition.Circle("6 mm"), "25 mm", SketchPlane.YZ),
        "val plate by volume(cylinder(6.mm, 25.mm).on(YZ))\n",
    )

    @Test
    fun anExtrusionAgainstItsPlanesNormalConvertsBothWays() = convertsBothWays(
        ExtrudeFeature(ProfileDefinition.Rectangle("30 mm", "20 mm"), "-8 mm", origin = listOf("0 mm", "0 mm", "4 mm")),
        "val plate by volume(box(30.mm, 20.mm, -8.mm).move(0.mm, 0.mm, 4.mm))\n",
    )

    @Test
    fun anExtrusionWithoutEndHasNoCodeForm() {
        val through = ExtrudeFeature(ProfileDefinition.Circle("4 mm"), "10 mm", operation = Operation.Cut(), extent = Extent.ThroughAll())
        val (document, id) = Part().adding("drill", through)
        assertIs<Conversion.NotConvertible>(Conversions(scripts).toCode(document.feature(id)))
    }

    @Test
    fun aScriptDrawsOnlyAnUnmovedBoxOrCylinderOnAnotherPlane() {
        val moved = "val a by volume(box(1.mm, 1.mm, 1.mm).move(1.mm, 0.mm, 0.mm).on(XZ))"
        assertTrue("on draws" in rejected(scripts.run(moved, emptyMap())).message)
        assertTrue("on draws" in rejected(scripts.run("val a by volume(box(1.mm, 1.mm, 1.mm).on(-XZ))", emptyMap())).message)
    }

    @Test
    fun editingOneBodyOfAScriptRebuildsOnlyThatBody() {
        val source = "volume(\"a\", box(10.mm, 10.mm, 10.mm))\nvolume(\"b\", cylinder(5.mm, 20.mm).move(30.mm, 0.mm, 0.mm))\n"
        val document = Part().adding("parts", CodeFeature(source)).first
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
            volume("cut", box(20.mm, 20.mm, 20.mm).cut(box(10.mm, 10.mm, 30.mm).move(5.mm, 5.mm, -5.mm)))
            volume("shared", intersect(box(20.mm, 20.mm, 20.mm), box(20.mm, 20.mm, 20.mm).move(10.mm, 10.mm, 10.mm)))
        """.trimIndent()
        val document = Part().adding("parts", CodeFeature(source)).first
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
