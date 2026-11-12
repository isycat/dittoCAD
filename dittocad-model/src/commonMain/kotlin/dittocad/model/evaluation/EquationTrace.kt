package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.code.Evaluated
import dittocad.code.Expression
import dittocad.code.evaluate
import dittocad.code.parseMaths
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.EquationCurve
import dittocad.model.document.EquationForm
import kotlin.math.cos
import kotlin.math.sin

/**
 * An [EquationCurve] evaluated: its points from its start to its end, each from its anchor in the sketch's plane, turned
 * as the curve is, as many as keep every chord within [DRAWN] of the curve; and the [spline] through them that bounds
 * its regions, a cubic matching the formula's point and direction at each, so much nearer it than the chords. Its exact
 * definition stays the formula.
 */
class EquationTrace(val points: List<Vec2>, val spline: BSplineCurve) {
    val start: Vec2 get() = points.first()
    val end: Vec2 get() = points.last()
}

/** [curve] evaluated with [parameters]; a [SketchSetupFailure] naming the curve and what is wrong where it has no trace. */
fun traceOf(curve: EquationCurve, parameters: Map<String, Quantity>): EquationTrace {
    val what = "curve ${curve.id}"
    val variable = curve.form.variable
    val dimension = variableDimension(curve.form)
    val from = quantity(curve.from, "$what's range start", parameters, dimension)
    val to = quantity(curve.to, "$what's range end", parameters, dimension)
    if (from == to) throw SketchSetupFailure(Problem("$what's range from '${curve.from}' to '${curve.to}' is empty", remedy = RANGE_REMEDY))
    val turn = quantity(curve.rotation, "$what's rotation", parameters, Dimension.ANGLE)
    val formulas = curve.form.formulas.map { formula -> parsed(formula, what) }
    val at = { value: Double ->
        val values = { name: String -> if (name == variable) Quantity(value, dimension) else parameters[name] }
        val results = formulas.mapIndexed { index, formula -> result(formula, values, curve.form.formulas[index], what) }
        local(curve.form, value, results, what).turned(turn)
    }
    val samples = sampled(from, to, at)
    return EquationTrace(samples.map { it.point }, splineThrough(samples, from, to, at))
}

/**
 * The cubic spline through [samples], one piece between each two, with the direction [at] has at each: a Hermite cubic
 * written as a B-spline, its parameter running from 0 at [from] to 1 at [to]. The directions are [at]'s differences
 * a step a millionth of the range long, either side within a piece, inward at the range's ends where the formula may
 * have no value beyond.
 */
private fun splineThrough(samples: List<Sample>, from: Double, to: Double, at: (Double) -> Vec2): BSplineCurve {
    val range = to - from
    val step = range * DIRECTION_STEP
    val directions = samples.mapIndexed { index, sample ->
        val v = sample.value
        val perStep = when (index) {
            0 -> (at(v) * -3.0 + at(v + step) * 4.0 - at(v + 2 * step)) * (1 / (2 * step))
            samples.lastIndex -> (at(v) * 3.0 - at(v - step) * 4.0 + at(v - 2 * step)) * (1 / (2 * step))
            else -> (at(v + step) - at(v - step)) * (1 / (2 * step))
        }
        perStep * range
    }
    val s = samples.map { (it.value - from) / range }.toMutableList().apply { this[lastIndex] = 1.0 }
    val points = listOf(flat(samples.first().point)) + samples.indices.toList().zipWithNext().flatMap { (i, j) ->
        val third = (s[j] - s[i]) / 3
        listOf(samples[i].point + directions[i] * third, samples[j].point - directions[j] * third, samples[j].point).map(::flat)
    }
    val knots = listOf(0.0) + s.flatMap { listOf(it, it, it) } + 1.0
    return BSplineCurve(CUBIC, knots, points)
}

private fun flat(point: Vec2) = Vec3(point.x, point.y, 0.0)

/** The dimension of [form]'s variable: x is a length, a polar curve's t an angle, a parametric one's a number. */
private fun variableDimension(form: EquationForm): Dimension = when (form) {
    is EquationForm.OfX -> Dimension.LENGTH
    is EquationForm.Parametric -> Dimension.NONE
    is EquationForm.Polar -> Dimension.ANGLE
}

/** The point [form] gives where its variable is [value], from the formulas' [results], before the curve is turned. */
private fun local(form: EquationForm, value: Double, results: List<Quantity>, what: String): Vec2 {
    val lengths = results.mapIndexed { index, result ->
        result.takeIf { it.dimension == Dimension.LENGTH }?.value
            ?: throw SketchSetupFailure(Problem("$what's formula '${form.formulas[index]}' is ${result.dimension}, not a length"))
    }
    return when (form) {
        is EquationForm.OfX -> Vec2(value, lengths[0])
        is EquationForm.Parametric -> Vec2(lengths[0], lengths[1])
        is EquationForm.Polar -> Vec2(cos(value), sin(value)) * lengths[0]
    }
}

private fun Vec2.turned(angle: Double): Vec2 = Vec2(x * cos(angle) - y * sin(angle), x * sin(angle) + y * cos(angle))

private fun parsed(formula: String, what: String): Expression = when (val read = parseMaths(formula)) {
    is Checked.Accepted -> read.value
    is Checked.Rejected -> throw SketchSetupFailure(Problem("$what's formula '$formula': ${read.diagnostics.first().message}"))
}

private fun result(expression: Expression, values: (String) -> Quantity?, formula: String, what: String): Quantity =
    when (val value = expression.evaluate(values)) {
        is Evaluated.Value -> value.quantity.takeIf { it.value.isFinite() }
            ?: throw SketchSetupFailure(Problem(notFinite("$what's formula", formula), remedy = RANGE_REMEDY))
        is Evaluated.Failed -> throw SketchSetupFailure(Problem("$what's formula '$formula': ${value.reason}"))
    }

private fun quantity(expression: String, what: String, parameters: Map<String, Quantity>, dimension: Dimension): Double =
    when (val value = evaluateExpression(expression, parameters)) {
        is Checked.Rejected -> throw SketchSetupFailure(Problem("$what '$expression': ${value.diagnostics.first().message}"))
        is Checked.Accepted -> value.value.takeIf { it.dimension == dimension }?.value
            ?.also { if (!it.isFinite()) throw SketchSetupFailure(Problem(notFinite(what, expression), remedy = NOT_FINITE_REMEDY)) }
            ?: throw SketchSetupFailure(Problem("$what '$expression' is ${value.value.dimension}, not $dimension"))
    }

/** A place along a curve: its variable's [value] there, and the [point] the formula gives for it. */
private class Sample(val value: Double, val point: Vec2)

/**
 * The points [at] gives from [from] to [to]: evenly at first, then each span halved while its middle lies further than
 * [DRAWN] from its chord, down to [DEEPEST] halvings, so a sharp bend is followed as closely as a gentle one.
 */
private fun sampled(from: Double, to: Double, at: (Double) -> Vec2): List<Sample> {
    val step = (to - from) / FIRST_SPANS
    val samples = (0..FIRST_SPANS).map { if (it == FIRST_SPANS) to else from + step * it }.map { Sample(it, at(it)) }
    return listOf(samples.first()) + samples.zipWithNext().flatMap { (a, b) -> refined(a, b, at, DEEPEST) }
}

/** The samples after [a] up to [b], the span between halved where it bends away from its chord. */
private fun refined(a: Sample, b: Sample, at: (Double) -> Vec2, depth: Int): List<Sample> {
    val middle = (a.value + b.value) / 2
    val m = Sample(middle, at(middle))
    return if (depth == 0 || distanceToChord(m.point, a.point, b.point) <= DRAWN) {
        listOf(b)
    } else {
        refined(a, m, at, depth - 1) + refined(m, b, at, depth - 1)
    }
}

private fun distanceToChord(p: Vec2, a: Vec2, b: Vec2): Double {
    val chord = b - a
    val length = chord.length
    return if (length == 0.0) p.distanceTo(a) else kotlin.math.abs(chord cross (p - a)) / length
}

// How far, in millimetres, a chord of the drawn trace may stand from the curve: a thousandth of a millimetre.
private const val DRAWN = 1e-3
private const val FIRST_SPANS = 32
private const val DEEPEST = 10
private const val CUBIC = 3

// The step a formula's direction is found over, as a share of the curve's range: its error near a millionth of it.
private const val DIRECTION_STEP = 1e-6
private const val RANGE_REMEDY = "give the curve a range its formulas have a value all along"
