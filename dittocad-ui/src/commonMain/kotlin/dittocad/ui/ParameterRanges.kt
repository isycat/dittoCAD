package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.isycat.compose.ditto.Limits
import com.isycat.compose.ditto.RangeLook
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

/** What [parameter]'s least and most values take: an expression of what the parameter is, a length staying a length, or nothing for none. */
@Composable
internal fun rangeCheck(parameter: Parameter, values: Map<String, Quantity>, exact: Map<String, ExactQuantity>): (String) -> FieldCheck =
    remember(values, exact, parameter.name) {
        val check = expressionCheck(values, values[parameter.name]?.dimension?.takeIf { it != Dimension.NONE }, exact)
        val taken = { text: String -> if (text.isBlank()) FieldCheck.Valid("", "") else check(text) }
        taken
    }

/** What [parameter]'s range button says: whether it has a least or a most value, and whether its value is past one. */
internal fun rangeLook(parameter: Parameter, values: Map<String, Quantity>): RangeLook = when {
    parameter.min == null && parameter.max == null -> RangeLook.None
    // One that comes to nothing, or a min above the max, is set all the same.
    else -> parameterLimits(parameter, values)?.let { RangeLook.of(it, values[parameter.name]?.let(::numberOf)) } ?: RangeLook.Set
}

/**
 * How far [parameter]'s value is dragged inside its field, with [values]: to its min and its max, as far as each comes to
 * a number of what it is, the field filled between the two. Null with neither, or with the min not below the max. Typing
 * goes past them.
 */
internal fun parameterLimits(parameter: Parameter, values: Map<String, Quantity>): Limits? {
    val dimension = values[parameter.name]?.dimension?.takeIf { it == Dimension.LENGTH || it == Dimension.ANGLE || it == Dimension.NONE }
        ?: return null
    val (least, most) = listOf(parameter.min, parameter.max).map { written ->
        written?.let { quantityOf(it, values, dimension) }?.let(::numberOf)
    }
    return Limits.of(least, most, marked = true)
}

/** The step between detents for a range [size] wide: about a tenth of it, rounded down to 1, 2 or 5 of a power of ten. */
internal fun detentStep(size: Double): Double {
    val tenth = size / DETENTS
    val power = 10.0.pow(floor(log10(tenth)))
    return NICE.first { it * power <= tenth * (1 + ROUNDING) } * power
}

internal val MIN: String get() = Language.spoken.min()
internal val MAX: String get() = Language.spoken.max()

private const val DETENTS = 10.0
private val NICE = listOf(5.0, 2.0, 1.0)
private const val ROUNDING = 1e-9
