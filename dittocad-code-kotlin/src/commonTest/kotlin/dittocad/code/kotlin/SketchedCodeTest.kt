package dittocad.code.kotlin

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureConversion
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchDirection
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.document.converting
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A script that extrudes the regions of a sketch drawn in the window: one element managed both ways, the sketch visual,
 * the extrusion code. It makes what a visual extrusion of the same regions makes, follows the sketch as it changes, and
 * converts to and from that visual extrusion, what reads its faces following.
 */
class SketchedCodeTest {
    private val scripts = KotlinScripts()

    private val sketch = FeatureId("F1")

    private val plate = FeatureId("F2")

    /** A rectangle drawn roughly, its corner on the origin, `width` wide and 20 mm high, with a 5 mm hole at its middle. */
    private fun outline(): SketchDefinition {
        val drawn = listOf(0.4 to -0.3, 41.0 to 1.0, 39.0 to 21.0, -1.0 to 19.0)
        val (points, corners) = drawn.fold(SketchDefinition() to emptyList<SketchPointId>()) { (sketch, ids), (x, y) ->
            sketch.addingPoint(x, y).let { (next, id) -> next to ids + id }
        }
        val (withLines, lines) = (0 until 4).fold(points to emptyList<SketchCurveId>()) { (sketch, ids), side ->
            sketch.addingCurve { SketchCurve.Line(it, corners[side], corners[(side + 1) % 4]) }.let { (next, id) -> next to ids + id }
        }
        val rectangle = listOf(
            SketchConstraint.Coincident(SketchPointId.ORIGIN, corners[0]),
            SketchConstraint.Horizontal(lines[0]),
            SketchConstraint.Horizontal(lines[2]),
            SketchConstraint.Vertical(lines[1]),
            SketchConstraint.Vertical(lines[3]),
            SketchConstraint.HorizontalDistance(corners[0], corners[1], "width"),
            SketchConstraint.VerticalDistance(corners[1], corners[2], "20 mm"),
        ).fold(withLines, SketchDefinition::constrained)
        val (withCentre, centre) = rectangle.addingPoint(21.0, 9.0)
        val (withCircle, circle) = withCentre.addingCurve { SketchCurve.Circle(it, centre, 4.0) }
        return listOf(
            SketchConstraint.Radius(circle, "5 mm"),
            SketchConstraint.HorizontalDistance(SketchPointId.ORIGIN, centre, "width / 2"),
            SketchConstraint.VerticalDistance(SketchPointId.ORIGIN, centre, "10 mm"),
        ).fold(withCircle, SketchDefinition::constrained)
    }

    private fun sketched(plate: FeatureDefinition = ExtrudeFeature(ProfileDefinition.Sketched(sketch), "10 mm")): Part = Part()
        .withParameter("width", "40 mm")
        .adding("outline", SketchFeature(outline())).first
        .adding("plate", plate).first

    private val source = "val outline by sketch()\nval plate by volume(extrude(outline, 10.mm))\n"

    private fun scripted(code: CodeFeature = CodeFeature(source, sketches = mapOf("outline" to sketch))): Part = Part()
        .withParameter("width", "40 mm")
        .adding("outline", SketchFeature(outline())).first
        .adding("plate", code).first

    private fun evaluated(part: Part, evaluator: Evaluator = Evaluator(scripts = scripts)): Evaluation =
        evaluator.evaluate(part).also { assertEquals(emptyList(), it.problems) }

    private fun volumeOf(evaluation: Evaluation): Double = evaluation.solids.values.sumOf { MassProperties.of(it).volume }

    @Test
    fun aScriptPatternsAlongOneSideAndRebuildsWhenThatSideChanges() {
        val side = outline().curves.first().id.value
        val text = "val outline by sketch()\nval plate by volume(box(2.mm, 2.mm, 2.mm).pattern(3, path(outline, \"$side\")))\n"
        val part = scripted(CodeFeature(text, sketches = mapOf("outline" to sketch)))
        val evaluator = Evaluator(scripts = scripts)
        val result = evaluated(part, evaluator)
        assertNear(24.0, volumeOf(result))
        assertNear(42.0, result.solids.getValue(BodyId("F2/plate")).bounds.maxX)
        val wider = evaluated(part.withParameter("width", "60 mm"), evaluator)
        assertNear(62.0, wider.solids.getValue(BodyId("F2/plate")).bounds.maxX)
    }

    @Test
    fun aScriptPathNeedsNoClosedRegion() {
        val (first, start) = SketchDefinition().addingPoint(0.0, 0.0)
        val (second, end) = first.addingPoint(0.0, 30.0)
        val line = second.addingCurve { SketchCurve.Line(it, start, end) }.first
        val text = "val guide by sketch()\nval row by volume(box(2.mm, 2.mm, 2.mm).pattern(4, path(guide)))\n"
        val code = CodeFeature(text, sketches = mapOf("guide" to sketch))
        val part = Part().adding("guide", SketchFeature(line)).first.adding("row", code).first
        val result = evaluated(part)
        assertNear(32.0, volumeOf(result))
        assertNear(32.0, result.solids.getValue(BodyId("F2/row")).bounds.maxY)
    }

    @Test
    fun aScriptExtrudesTheRegionsOfTheSketchItIsBoundTo() {
        val evaluation = evaluated(scripted())
        assertNear(40.0 * 20.0 * 10.0 - PI * 25.0 * 10.0, volumeOf(evaluation))
        val body = evaluation.solids.getValue(BodyId("F2/plate"))
        assertTrue(body.faces.any { it.name.value == "F2/plate.extrude0.top" }, body.faces.map { it.name.value }.toString())
        assertNear(volumeOf(evaluated(sketched())), volumeOf(evaluation))
    }

    @Test
    fun anEditOfTheSketchRebuildsTheScriptsVolume() {
        val evaluator = Evaluator(scripts = scripts)
        evaluated(scripted(), evaluator)
        val wider = evaluated(scripted().withParameter("width", "60 mm"), evaluator)
        assertNear(60.0 * 20.0 * 10.0 - PI * 25.0 * 10.0, volumeOf(wider))
    }

    @Test
    fun aScriptPicksRegionsByName() {
        val regions = evaluated(scripted()).sketches.getValue(sketch).regions
        val names = assertIs<dittocad.kernel.diagnostics.Outcome.Done<List<dittocad.model.evaluation.SketchRegion>>>(regions).value.map {
            it.name
        }
        val picked = "val outline by sketch()\nval plate by volume(extrude(outline, 10.mm, \"${names.first()}\"))\n"
        val visual = sketched(ExtrudeFeature(ProfileDefinition.Sketched(sketch, listOf(names.first())), "10 mm"))
        assertNear(volumeOf(evaluated(visual)), volumeOf(evaluated(scripted(CodeFeature(picked, sketches = mapOf("outline" to sketch))))))
    }

    /** The hole's inside is a region too (owner report, 2026-11-16): a script names it, and naming none still leaves the hole. */
    @Test
    fun aScriptPicksTheInsideOfAHoleByName() {
        val regions = evaluated(scripted()).sketches.getValue(sketch).regions.orThrow()
        val disc = regions.single { !it.filled }
        val picked = "val outline by sketch()\nval plate by volume(extrude(outline, 10.mm, \"${disc.name}\"))\n"
        assertNear(PI * 25.0 * 10.0, volumeOf(evaluated(scripted(CodeFeature(picked, sketches = mapOf("outline" to sketch))))))
        assertNear(40.0 * 20.0 * 10.0 - PI * 25.0 * 10.0, volumeOf(evaluated(scripted())))
    }

    @Test
    fun aScriptWithNoSketchPickedSaysWhichInputIsUnbound() {
        val problems = Evaluator(scripts = scripts).evaluate(scripted(CodeFeature(source))).problems
        assertTrue(problems.any { "outline" in it.said.toString() }, problems.toString())
    }

    /** The plate's top edges rounded, read by the face name the extrusion gives its top. */
    private fun rounded(part: Part, top: String) =
        part.adding("round", BlendFeature(emptyList(), "2 mm", faces = listOf(FaceReference(top)))).first

    private fun converted(part: Part): Part {
        val values = Evaluator(scripts = scripts).evaluate(part).parameters.inScope
        return assertIs<FeatureConversion.Done>(part.converting(plate, scripts, values)).part
    }

    @Test
    fun aVisualExtrusionOfASketchConvertsToCodeTheSketchStayingVisual() {
        val visual = rounded(sketched(), "F2.top")
        val code = converted(visual)
        val definition = assertIs<CodeFeature>(code.feature(plate).definition)
        assertEquals(CodeFeature(source, sketches = mapOf("outline" to sketch)), definition)
        assertIs<SketchFeature>(code.feature(sketch).definition)
        assertEquals(listOf(FaceReference("F2/plate.extrude0.top")), (code.feature(FeatureId("F3")).definition as BlendFeature).faces)
        assertNear(volumeOf(evaluated(visual)), volumeOf(evaluated(code)))
        assertEquals(visual, converted(code), "converting back gives the part as it was")
    }

    @Test
    fun aSketchExtrudedAndMovedStaysCodeAndSaysWhy() {
        val moved = "val outline by sketch()\nval plate by volume(extrude(outline, 10.mm).move(0.mm, 0.mm, 5.mm))\n"
        val part = scripted(CodeFeature(moved, sketches = mapOf("outline" to sketch)))
        val refused = assertIs<FeatureConversion.Refused>(part.converting(plate, scripts, mapOf()))
        assertTrue("stays where" in refused.reason, refused.reason)
    }

    private val turned = "val outline by sketch()\nval plate by volume(revolve(outline, X, 90.deg))\n"

    @Test
    fun aScriptTurnsTheRegionsOfItsSketchAsAVisualRevolveDoes() {
        val visual = sketched(RevolveFeature(ProfileDefinition.Sketched(sketch), RevolveAxis.OfSketch(SketchDirection.X), "90 deg"))
        val code = scripted(CodeFeature(turned, sketches = mapOf("outline" to sketch)))
        // A quarter turn of the 40 by 20 plate about its edge, less the quarter ring its hole, 10 mm out, sweeps.
        val expected = PI / 4 * (20.0 * 20.0 * 40.0) - PI / 2 * 10.0 * PI * 25.0
        assertNear(expected, volumeOf(evaluated(visual)))
        assertNear(expected, volumeOf(evaluated(code)))
    }

    @Test
    fun aVisualRevolveOfASketchConvertsToCodeAndBack() {
        val visual = sketched(RevolveFeature(ProfileDefinition.Sketched(sketch), RevolveAxis.OfSketch(SketchDirection.X), "90 deg"))
        val code = converted(visual)
        assertEquals(CodeFeature(turned, sketches = mapOf("outline" to sketch)), code.feature(plate).definition)
        assertEquals(visual, converted(code))
        val aboutY = sketched(RevolveFeature(ProfileDefinition.Sketched(sketch), angle = "360 deg"))
        val full = assertIs<CodeFeature>(converted(aboutY).feature(plate).definition)
        assertEquals("val outline by sketch()\nval plate by volume(revolve(outline, 360.deg))\n", full.source)
    }

    @Test
    fun aScriptTurnsItsSketchAboutALineOfItAndConvertsToAndFromAVisualRevolve() {
        // The plate's bottom edge, along the sketch's X axis: a quarter turn about it sweeps what one about X does.
        val bottom = outline().curves.first().id
        val visual = sketched(RevolveFeature(ProfileDefinition.Sketched(sketch), RevolveAxis.Line(bottom), "90 deg"))
        val source = "val outline by sketch()\nval plate by volume(revolve(outline, outline.line(\"$bottom\"), 90.deg))\n"
        val code = converted(visual)
        assertEquals(CodeFeature(source, sketches = mapOf("outline" to sketch)), code.feature(plate).definition)
        assertNear(PI / 4 * (20.0 * 20.0 * 40.0) - PI / 2 * 10.0 * PI * 25.0, volumeOf(evaluated(code)))
        assertEquals(visual, converted(code))
        val missing = scripted(CodeFeature(source.replace("$bottom", "nothing"), sketches = mapOf("outline" to sketch)))
        val problems = Evaluator(scripts = scripts).evaluate(missing).problems
        assertTrue(problems.any { "no line 'nothing'" in it.said.toString() }, problems.toString())
    }

    private fun assertNear(expected: Double, actual: Double) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "expected $expected, got $actual")
}
