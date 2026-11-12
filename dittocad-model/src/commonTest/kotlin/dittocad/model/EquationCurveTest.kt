package dittocad.model

import dittocad.code.units.Quantity
import dittocad.code.units.Unit
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.model.document.EquationCurve
import dittocad.model.document.EquationForm
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SketchRegion
import dittocad.model.evaluation.SketchSetupFailure
import dittocad.model.evaluation.namesIn
import dittocad.model.evaluation.solveSketch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Curves a formula draws: placed by their anchor, their ends where the formula puts them, reading parameters by name. */
class EquationCurveTest {
    private val parameters = mapOf("amplitude" to Quantity.of(10.0, Unit.MILLIMETRE))

    /** A sketch with one curve [form] draws from [from] to [to], turned [rotation], its anchor held at ([x], [y]). */
    private fun sketch(
        form: EquationForm,
        from: String,
        to: String,
        rotation: String = "0 deg",
        x: String = "5 mm",
        y: String = "3 mm",
    ): Pair<SketchDefinition, SketchCurveId> {
        val (withAnchor, anchor) = SketchDefinition().addingPoint(4.0, 2.0)
        val (withStart, start) = withAnchor.addingPoint(0.0, 0.0)
        val (withEnd, end) = withStart.addingPoint(50.0, 0.0)
        val (withCurve, curve) = withEnd.addingCurve { EquationCurve(it, anchor, start, end, form, from, to, rotation) }
        return listOf(
            SketchConstraint.HorizontalDistance(SketchPointId.ORIGIN, anchor, x),
            SketchConstraint.VerticalDistance(SketchPointId.ORIGIN, anchor, y),
        ).fold(withCurve, SketchDefinition::constrained) to curve
    }

    private fun near(expected: Vec2, actual: Vec2, within: Double = 1e-6) =
        assertTrue(expected.distanceTo(actual) <= within, "expected $expected, was $actual")

    @Test
    fun aCurveOfXRunsWhereItsFormulaPutsItFromItsAnchorAndHoldsItsEnds() {
        val (drawn, id) = sketch(EquationForm.OfX("amplitude * sin(x / 10 mm)"), "0 mm", "20 mm * PI")
        val solve = solveSketch(drawn, parameters)
        val curve = drawn.curves.single() as EquationCurve
        val anchor = Vec2(5.0, 3.0)
        near(anchor, solve.geometry.points.getValue(curve.anchor))
        near(anchor, solve.geometry.points.getValue(curve.start))
        near(anchor + Vec2(20 * PI, 0.0), solve.geometry.points.getValue(curve.end))
        val trace = solve.geometry.traces.getValue(id)
        assertTrue(trace.size > 32, "the trace follows the bends, ${trace.size} points")
        trace.forEach { point ->
            val local = point - anchor
            assertTrue(abs(local.y - 10 * sin(local.x / 10)) <= 1e-9, "a trace point lies on the curve: $local")
        }
        // Between its points the trace stands no further than a thousandth of a millimetre from the curve.
        val worst = trace.zipWithNext().maxOf { (a, b) ->
            val m = (a + b) * 0.5 - anchor
            abs(m.y - 10 * sin(m.x / 10))
        }
        assertTrue(worst <= 2e-3, "the chords keep within the drawn tolerance, worst $worst")
    }

    @Test
    fun aTurnedPolarCurveMovesAsOneWithItsAnchor() {
        val (drawn, _) = sketch(EquationForm.Polar("20 mm"), "0 deg", "90 deg", rotation = "30 deg", x = "0 mm", y = "0 mm")
        val curve = drawn.curves.single() as EquationCurve
        val solve = solveSketch(drawn, emptyMap())
        val turn = PI / 6
        near(Vec2(20 * cos(turn), 20 * sin(turn)), solve.geometry.points.getValue(curve.start))
        near(Vec2(20 * cos(turn + PI / 2), 20 * sin(turn + PI / 2)), solve.geometry.points.getValue(curve.end))
        solve.geometry.traces.getValue(curve.id).forEach { assertTrue(abs(sqrt(it dot it) - 20) <= 1e-9) }
    }

    @Test
    fun aConstraintOnAnEndMovesTheWholeCurve() {
        val (drawn, _) = sketch(EquationForm.Parametric("t * 10 mm", "t * t * 10 mm"), "0", "2")
        val curve = drawn.curves.single() as EquationCurve
        // Its anchor's place given up, its end held instead: the anchor follows.
        val held = drawn.copy(constraints = emptyList())
            .constrained(SketchConstraint.Coincident(SketchPointId.ORIGIN, curve.end))
        val solve = solveSketch(held, emptyMap())
        near(Vec2(0.0, 0.0), solve.geometry.points.getValue(curve.end))
        near(Vec2(-20.0, -40.0), solve.geometry.points.getValue(curve.anchor))
        near(Vec2(-20.0, -40.0), solve.geometry.points.getValue(curve.start))
        assertTrue(solve.conflicting.isEmpty())
    }

    @Test
    fun theCurveReadsItsParametersButNotItsOwnVariable() {
        val (drawn, _) = sketch(EquationForm.OfX("amplitude * sin(x / pitch)"), "0 mm", "length")
        assertEquals(setOf("amplitude", "pitch", "length"), namesIn(drawn))
        val curve = drawn.curves.single()
        val renamed = curve.renamed("amplitude", "height") as EquationCurve
        assertEquals(EquationForm.OfX("height * sin(x / pitch)"), renamed.form)
        assertEquals(curve, curve.renamed("x", "width"))
        assertNull(curve.renamed("pitch", "x"), "a parameter named x would be hidden from the formula")
    }

    @Test
    fun aFormulaThatIsNotALengthSaysSo() {
        val (drawn, _) = sketch(EquationForm.OfX("sin(x / 10 mm)"), "0 mm", "10 mm")
        val failure = assertFailsWith<SketchSetupFailure> { solveSketch(drawn, emptyMap()) }
        assertTrue("not a length" in failure.problem.message, failure.problem.message)
    }

    @Test
    fun aRangeWhereTheFormulaHasNoValueSaysSo() {
        val (drawn, _) = sketch(EquationForm.OfX("10 mm * sqrt(x / 1 mm)"), "-1 mm", "10 mm")
        val failure = assertFailsWith<SketchSetupFailure> { solveSketch(drawn, emptyMap()) }
        assertTrue(failure.problem.message.startsWith("curve C4's formula"), failure.problem.message)
    }

    @Test
    fun aCurveAndTheLineAcrossItsEndsBoundTheAreaUnderIt() {
        val (drawn, _) = sketch(EquationForm.OfX("amplitude * sin(x / 10 mm)"), "0 mm", "10 mm * PI")
        val curve = drawn.curves.single() as EquationCurve
        val closed = drawn.addingCurve { SketchCurve.Line(it, curve.end, curve.start) }.first
        val regions = solveSketch(closed, parameters).on(Frame.WORLD).regions
        val region = assertIs<Outcome.Done<List<SketchRegion>>>(regions).value.single()
        val body = Solids.extrude(region.profile, Frame.WORLD, 2.0, "under").orThrow()
        // Under one arch of 10 sin(x / 10): 10 * 10 * 2 square millimetres, twice that extruded 2 mm.
        val volume = MassProperties.of(body).volume
        assertTrue(abs(volume - 400.0) <= 1e-6, "the arch's volume is $volume")
        assertEquals(emptyList(), BodyCheck.findings(body))
    }
}
