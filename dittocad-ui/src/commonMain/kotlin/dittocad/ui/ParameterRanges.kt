package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dittocad.code.ExactQuantity
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.model.document.Parameter
import dittocad.model.document.withAssemblyParameterRange
import dittocad.model.document.withParameterRange
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong

/** Gives [scope]'s parameter [name] [min] and [max], each null for none. */
fun Session.setParameterRange(scope: ParameterScope, name: String, min: String?, max: String?) = changeDocument(
    when (scope) {
        is ParameterScope.OfPart -> document.updatingPart(scope.part) { it.withParameterRange(name, min, max) }
        is ParameterScope.OfAssembly -> document.withAssemblyParameterRange(scope.assembly, name, min, max)
        ParameterScope.OfDocument -> document.withParameterRange(name, min, max)
    },
)

/**
 * A parameter's least and most values, opened from its name (owner, 2026-11-30): each typed as any value is, of what
 * the parameter is, a length staying a length; left empty, none.
 */
@Composable
internal fun ParameterRange(
    session: Session,
    scope: ParameterScope,
    parameter: Parameter,
    values: Map<String, Quantity>,
    exact: Map<String, ExactQuantity>,
) {
    val dimension = values[parameter.name]?.dimension?.takeIf { it != Dimension.NONE }
    val check = expressionCheck(values, dimension, exact)
    val orNone = { text: String -> if (text.isBlank()) FieldCheck.Valid("", "") else check(text) }
    Column(Modifier.padding(start = LABEL_WIDTH / 2).testTag("$PARAMETER_RANGE:${parameter.name}")) {
        NumberField(MIN, parameter.min.orEmpty(), orNone, { written ->
            session.setParameterRange(scope, parameter.name, written.ifBlank { null }, parameter.max)
        }, placeholder = Language.spoken.pickerNone())
        NumberField(MAX, parameter.max.orEmpty(), orNone, { written ->
            session.setParameterRange(scope, parameter.name, parameter.min, written.ifBlank { null })
        }, placeholder = Language.spoken.pickerNone())
    }
}

/**
 * The slider [parameter]'s value is dragged on inside its box, with [values]: where its min and max both come to
 * numbers of what it is, the min below the max; null otherwise. A drag is one edit, undone whole.
 */
internal fun Session.parameterSlider(scope: ParameterScope, parameter: Parameter, values: Map<String, Quantity>): InBoxSlider? {
    val value = values[parameter.name] ?: return null
    val shown = SliderUnit.of(value.dimension) ?: return null
    val (least, most) = listOf(parameter.min, parameter.max).map { written ->
        written?.let { quantityOf(it, values, value.dimension) }?.value?.times(shown.scale) ?: return null
    }
    if (most <= least) return null
    return InBoxSlider(
        least,
        most,
        value.value * shown.scale,
        written = { at -> shown.written(at, detentStep(most - least)) },
        SliderDrag(begin = ::beginGesture, drag = { setParameter(scope, parameter.name, it) }, end = ::endGesture),
    )
}

/** How a slider shows a value of a dimension: in millimetres, degrees or as a plain number, [scale] times the value. */
private enum class SliderUnit(val scale: Double, val unit: String) {
    LENGTH(1.0, " mm"),
    ANGLE(DEGREES_A_RADIAN, " deg"),
    NUMBER(1.0, ""),
    ;

    /** [value] written in this unit, to a tenth of a detent [step] apart: `12.5 mm`. */
    fun written(value: Double, step: Double): String = writtenTo(value, detentStep(step)) + unit

    companion object {
        fun of(dimension: Dimension): SliderUnit? = when (dimension) {
            Dimension.LENGTH -> LENGTH
            Dimension.ANGLE -> ANGLE
            Dimension.NONE -> NUMBER
            else -> null
        }
    }
}

/** [value] to the nearest [fine], a 1, 2 or 5 of a power of ten, written in full with no more places than [fine] has. */
internal fun writtenTo(value: Double, fine: Double): String {
    val places = (-floor(log10(fine) + PLACES_EPSILON)).toInt().coerceAtLeast(0)
    val scaled = (value / fine).roundToLong() * (fine * 10.0.pow(places)).roundToLong()
    val sign = if (scaled < 0) "-" else ""
    val digits = abs(scaled).toString().padStart(places + 1, '0')
    val whole = digits.dropLast(places)
    val tail = digits.takeLast(places).trimEnd('0')
    return sign + whole + if (tail.isEmpty()) "" else ".$tail"
}

private const val DEGREES_A_RADIAN = 180.0 / PI
private const val PLACES_EPSILON = 1e-9
private val MIN: String get() = Language.spoken.min()
private val MAX: String get() = Language.spoken.max()

/** Marks a parameter's opened least and most values. */
const val PARAMETER_RANGE = "parameter-range"
