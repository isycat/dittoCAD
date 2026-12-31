package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.Axis
import com.isycat.compose.ditto.AxisField
import com.isycat.compose.ditto.NumberField as SharedNumberField

/**
 * A point's or a turn's x, y and z, one row of three small fields that unfolds to a row for each at a press on its
 * [label]: each of the [values] kept as typed, as any value is ([KeptValue]).
 */
@Composable
fun XyzField(
    label: String,
    values: List<String>,
    check: (String) -> FieldCheck,
    showUnit: Boolean = true,
    onCommit: (Int, String) -> Unit,
) {
    val typed = remember { TypedLast() }
    // Every digit kept shows while the row is typed in, the document's places at rest.
    var typedIn by remember { mutableStateOf(false) }
    val (x, y, z) = values.mapIndexed { index, value -> key(index) { rememberKeptValue(value, check, typed) { onCommit(index, it) } } }
    val unit = listOf(x, y, z).firstNotNullOfOrNull { it.shown.unit }
    val enters = entersAsValues()
    AxisField(
        label,
        keyboardIn(entered = {
            typedIn = true
        }, left = { typedIn = false }).leavesForHistory().typingField { it.hasFocus }.testTag("$XYZ_FIELD:$label"),
    ) { axis, place ->
        val kept = when (axis) {
            Axis.X -> x
            Axis.Y -> y
            Axis.Z -> z
        }
        val shown = kept.shown
        SharedNumberField(
            shown.number,
            kept::set,
            "$label ${axis.name}",
            place,
            unit.takeIf { showUnit },
            onLive = kept::live,
            decimals = if (typedIn) VALUE_PLACES else Units.decimals,
            sum = shown.sum,
            onSum = kept::sum,
            maths = x.maths,
            axis = axis.color(),
            error = shown.wrong,
            onEnter = enters,
        )
    }
}

/** Marks an x, y and z row, by its label. */
const val XYZ_FIELD = "xyz-field"
