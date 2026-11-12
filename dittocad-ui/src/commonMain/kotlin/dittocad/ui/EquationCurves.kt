package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Functions
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import dittocad.code.Checked
import dittocad.code.Evaluated
import dittocad.code.evaluate
import dittocad.code.parseMaths
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec2
import dittocad.model.document.EquationCurve
import dittocad.model.document.EquationForm
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition

/** What an equation curve is shown with: in lists, on its command, and in the inspector. */
val EQUATION_ICON: ImageVector get() = Icons.Outlined.Functions

/** The ways a formula draws a curve, as the inspector offers them. */
private enum class EquationKind(val title: String, val form: EquationForm, val from: String, val to: String) {
    OF_X("y(x)", EquationForm.OfX(DEFAULT_WAVE), "0 mm", "40 mm"),
    PARAMETRIC("x(t), y(t)", EquationForm.Parametric("20 mm * cos(t)", "10 mm * sin(t)"), "0", "PI"),
    POLAR("r(t)", EquationForm.Polar("10 mm + 2 mm * t / 1 rad"), "0 deg", "360 deg"),
    ;

    companion object {
        fun of(form: EquationForm): EquationKind = when (form) {
            is EquationForm.OfX -> OF_X
            is EquationForm.Parametric -> PARAMETRIC
            is EquationForm.Polar -> POLAR
        }
    }
}

/** [this] sketch with a new equation curve whose anchor is at [at]: a wave, its formula there to be written over. */
fun SketchDefinition.withEquationCurve(at: Vec2): Pair<SketchDefinition, SketchCurveId> {
    val (withAnchor, anchor) = addingPoint(at.x, at.y)
    val (withStart, start) = withAnchor.addingPoint(at.x, at.y)
    val (withEnd, end) = withStart.addingPoint(at.x + DEFAULT_LENGTH, at.y)
    val kind = EquationKind.OF_X
    return withEnd.addingCurve { EquationCurve(it, anchor, start, end, kind.form, kind.from, kind.to) }
}

/** An equation curve as it is listed: by what draws it, as "Curve y = 5 mm * sin(x / 5 mm)". */
fun equationName(curve: EquationCurve): String = "Curve " + when (val form = curve.form) {
    is EquationForm.OfX -> "y = ${form.y}"
    is EquationForm.Parametric -> "x = ${form.x}, y = ${form.y}"
    is EquationForm.Polar -> "r = ${form.r}"
}

/**
 * The equation curve [curve] of sketch [feature] in the inspector: how its formula draws it, the formulas, the range of
 * its variable and how far it is turned, each checked as it is typed and kept as written.
 */
@Composable
fun EquationCurveSection(session: Session, feature: FeatureId, curve: EquationCurve) {
    val parameters = session.evaluation.parameters.inScope
    val edit = { change: (EquationCurve) -> EquationCurve ->
        session.editSketch(feature) { sketch ->
            sketch.copy(curves = sketch.curves.map { if (it.id == curve.id) change(it as EquationCurve) else it })
        }
    }
    Heading(equationName(curve))
    Choice("Formula", EquationKind.entries, EquationKind.of(curve.form), EquationKind::title) { kind ->
        edit { it.copy(form = kind.form, from = kind.from, to = kind.to) }
    }
    val variable = curve.form.variable
    val sample = variableSample(curve, parameters)
    val formula = formulaCheck(parameters, variable, sample)
    when (val form = curve.form) {
        is EquationForm.OfX -> NumberField("y", form.y, formula, { y -> edit { it.copy(form = form.copy(y = y)) } })
        is EquationForm.Parametric -> {
            NumberField("x", form.x, formula, { x -> edit { it.copy(form = form.copy(x = x)) } })
            NumberField("y", form.y, formula, { y -> edit { it.copy(form = form.copy(y = y)) } })
        }
        is EquationForm.Polar -> NumberField("r", form.r, formula, { r -> edit { it.copy(form = form.copy(r = r)) } })
    }
    val range = expressionCheck(parameters, sample.dimension)
    NumberField("$variable from", curve.from, range, { from -> edit { it.copy(from = from) } })
    NumberField("$variable to", curve.to, range, { to -> edit { it.copy(to = to) } })
    NumberField("Rotation", curve.rotation, expressionCheck(parameters, Dimension.ANGLE), { rotation ->
        edit { it.copy(rotation = rotation) }
    })
    Caption("Bounds no region yet: a region's edges are lines, circles and arcs for now")
}

/** Where [curve]'s variable starts, as a quantity its formulas are checked at; zero of its kind where that has no value. */
private fun variableSample(curve: EquationCurve, parameters: Map<String, Quantity>): Quantity {
    val dimension = when (curve.form) {
        is EquationForm.OfX -> Dimension.LENGTH
        is EquationForm.Parametric -> Dimension.NONE
        is EquationForm.Polar -> Dimension.ANGLE
    }
    val start = (parseMaths(curve.from) as? Checked.Accepted)?.value?.evaluate(parameters::get) as? Evaluated.Value
    return start?.quantity?.takeIf { it.dimension == dimension } ?: Quantity(0.0, dimension)
}

/** Checks a formula that reads [variable], as at [sample], wanting a length; what it is at one place says nothing of the curve. */
private fun formulaCheck(parameters: Map<String, Quantity>, variable: String, sample: Quantity): (String) -> FieldCheck = { text ->
    when (val read = parseMaths(text)) {
        is Checked.Rejected -> FieldCheck.Invalid(read.diagnostics.first().message)
        is Checked.Accepted -> when (val value = read.value.evaluate { name -> if (name == variable) sample else parameters[name] }) {
            is Evaluated.Failed -> FieldCheck.Invalid(value.reason)
            is Evaluated.Value -> if (value.quantity.dimension == Dimension.LENGTH) {
                FieldCheck.Valid(null, text.trim())
            } else {
                FieldCheck.Invalid("this is ${value.quantity.dimension}; a length is wanted")
            }
        }
    }
}

// A new curve's wave: one written to be written over, five millimetres high, a turn every 10π millimetres.
private const val DEFAULT_WAVE = "5 mm * sin(x / 5 mm)"
private const val DEFAULT_LENGTH = 40.0
