package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The width of the labels before fields and choices, so they line up down a panel. */
val LABEL_WIDTH = 84.dp

/**
 * A row's label, before its value: on one line, whole, never wrapped or cut short (owner, 2026-11-19 and 2026-11-24).
 * It is at least [LABEL_WIDTH] wide, so the values of a panel line up, and wider where its words need.
 */
@Composable
fun FieldLabel(text: String, modifier: Modifier = Modifier) = RowLabel(text, modifier.labelWidth())

/** As wide as a row's label is: see [FieldLabel]. */
fun Modifier.labelWidth(): Modifier = widthIn(min = LABEL_WIDTH)

/**
 * The one row of a label and a typed value, every value of the inspector, the settings and a box on the model laid out
 * by it (owner, 2026-11-24): the [label] on one line, whole, never wrapped or cut short, and the [value] after it at the
 * row's end, as wide as what it holds needs ([ValueBox]). Each is given the modifier that places it.
 */
@Composable
fun ValueRow(label: @Composable (Modifier) -> Unit, value: @Composable (Modifier) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        label(Modifier.padding(end = 8.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { value(Modifier) }
    }
}

/** A row's label on one line, whole: never wrapped, never cut short. */
@Composable
fun RowLabel(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, modifier = modifier)
