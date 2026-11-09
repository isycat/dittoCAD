package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * A point's x, y and z as one row, folded at first: three small fields side by side, each edited in place, a value
 * written without its unit where it is a plain number in the unit lengths are shown in. A click on the label opens a
 * full field for each, with its unit; another folds them again.
 */
@Composable
fun XyzField(label: String, values: List<String>, check: (String) -> FieldCheck, onCommit: (Int, String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.width(LABEL_WIDTH).pointerHoverIcon(PointerIcon.Hand).clickable { open = !open }.testTag("$XYZ_FIELD:$label"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            val fold = if (open) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight
            Icon(fold, null, Modifier.padding(start = 2.dp).size(FOLD), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!open) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                values.forEachIndexed { index, value ->
                    InlineValue(value, check, { onCommit(index, it) }, Modifier.weight(1f).testTag("$XYZ_FIELD:$label:${AXES[index]}"))
                }
            }
        }
    }
    if (open) values.forEachIndexed { index, value -> NumberField(AXES[index], value, check, { onCommit(index, it) }) }
}

/**
 * One value of a folded point: shown [bare], edited as typed, a bare number taken in the unit lengths are shown in;
 * Enter or leaving it takes what checks, Escape puts it back.
 */
@Composable
private fun InlineValue(definition: String, check: (String) -> FieldCheck, onCommit: (String) -> Unit, modifier: Modifier) {
    var text by remember(definition) { mutableStateOf(bare(definition)) }
    val result = check(text)
    var focused by remember { mutableStateOf(false) }
    fun commit() {
        val valid = result as? FieldCheck.Valid ?: return
        if (valid.definition != definition) onCommit(valid.definition)
    }
    Field(
        text,
        { text = it },
        modifier.onFocusChanged { state ->
            if (focused && !state.isFocused) if (result is FieldCheck.Valid) commit() else text = bare(definition)
            focused = state.isFocused
        }.onPreviewKeyEvent { event ->
            val down = event.type == KeyEventType.KeyDown
            when {
                down && event.key == Key.Enter -> true.also { commit() }
                down && event.key == Key.Escape -> true.also { text = bare(definition) }
                else -> false
            }
        },
        invalid = result is FieldCheck.Invalid,
    )
}

/** [value] without its unit where it is a plain number in the unit lengths are shown in. */
internal fun bare(value: String): String =
    PLAIN.matchEntire(value.trim())?.takeIf { it.groupValues[2] == Units.length.symbol }?.groupValues?.get(1) ?: value.trim()

/** Marks a folded x, y and z row, by its label. */
const val XYZ_FIELD = "xyz-field"

private val AXES = listOf("x", "y", "z")
private val PLAIN = Regex("""(-?\d+(?:\.\d+)?)\s*([A-Za-z]+)""")
private val FOLD = 14.dp
private val GAP = 6.dp
