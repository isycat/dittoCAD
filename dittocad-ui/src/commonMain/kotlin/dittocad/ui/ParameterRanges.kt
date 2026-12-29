package dittocad.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Limits
import com.isycat.compose.ditto.PropertyRow
import dittocad.code.ExactQuantity
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.model.document.Parameter
import dittocad.model.document.withAssemblyParameterRange
import dittocad.model.document.withParameterRange
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Gives [scope]'s parameter [name] [min] and [max], each null for none. */
fun Session.setParameterRange(scope: ParameterScope, name: String, min: String?, max: String?) = changeDocument(
    when (scope) {
        is ParameterScope.OfPart -> document.updatingPart(scope.part) { it.withParameterRange(name, min, max) }
        is ParameterScope.OfAssembly -> document.withAssemblyParameterRange(scope.assembly, name, min, max)
        ParameterScope.OfDocument -> document.withParameterRange(name, min, max)
    },
)

/**
 * A parameter's least and most values, opened from its name (owner, 2026-11-30), side by side in one row: each typed as
 * any value is, of what the parameter is, a length staying a length; left empty, none.
 */
@Composable
internal fun ParameterRange(
    session: Session,
    scope: ParameterScope,
    parameter: Parameter,
    values: Map<String, Quantity>,
    exact: Map<String, ExactQuantity>,
) {
    val orNone = remember(values, exact, parameter.name) {
        val check = expressionCheck(values, values[parameter.name]?.dimension?.takeIf { it != Dimension.NONE }, exact)
        val taken = { text: String -> if (text.isBlank()) FieldCheck.Valid("", "") else check(text) }
        taken
    }
    val room = Modifier.padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 12.dp)
    PropertyRow(Language.spoken.range(), room.testTag("$PARAMETER_RANGE:${parameter.name}")) {
        ValueField(MIN, parameter.min.orEmpty(), orNone, { written ->
            session.setParameterRange(scope, parameter.name, written.ifBlank { null }, parameter.max)
        }, Modifier.weight(1f), placeholder = MIN)
        ValueField(MAX, parameter.max.orEmpty(), orNone, { written ->
            session.setParameterRange(scope, parameter.name, parameter.min, written.ifBlank { null })
        }, Modifier.weight(1f), placeholder = MAX)
    }
}

/**
 * How far [parameter]'s value is dragged inside its field, with [values]: where its min and max both come to numbers of
 * what it is, the min below the max; null otherwise. Typing goes past them.
 */
internal fun parameterLimits(parameter: Parameter, values: Map<String, Quantity>): Limits? {
    val dimension = values[parameter.name]?.dimension?.takeIf { it == Dimension.LENGTH || it == Dimension.ANGLE || it == Dimension.NONE }
        ?: return null
    val (least, most) = listOf(parameter.min, parameter.max).map { written ->
        written?.let { quantityOf(it, values, dimension) }?.let(::numberOf) ?: return null
    }
    return Limits(least, most, soft = true).takeIf { least < most }
}

/** The step between detents for a range [size] wide: about a tenth of it, rounded down to 1, 2 or 5 of a power of ten. */
internal fun detentStep(size: Double): Double {
    val tenth = size / DETENTS
    val power = 10.0.pow(floor(log10(tenth)))
    return NICE.first { it * power <= tenth * (1 + ROUNDING) } * power
}

private val MIN: String get() = Language.spoken.min()
private val MAX: String get() = Language.spoken.max()

/** Marks a parameter's opened least and most values. */
const val PARAMETER_RANGE = "parameter-range"

private const val DETENTS = 10.0
private val NICE = listOf(5.0, 2.0, 1.0)
private const val ROUNDING = 1e-9
