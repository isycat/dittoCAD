package dittocad.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The width of the labels before fields and choices, so they line up down a panel. */
val LABEL_WIDTH = 84.dp

/** The widest a row's label goes before it wraps onto another line: never cut short. */
val LABEL_MOST = 168.dp

/**
 * A row's label, before its value: never cut short. It is [LABEL_WIDTH] wide, so the
 * values of a panel line up, and wider where its words need, up to [LABEL_MOST], past which it wraps.
 */
@Composable
fun FieldLabel(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = modifier.labelWidth())

/** As wide as a row's label is: see [FieldLabel]. */
fun Modifier.labelWidth(): Modifier = widthIn(min = LABEL_WIDTH, max = LABEL_MOST)
