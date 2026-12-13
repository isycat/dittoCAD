package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/**
 * A point's x, y and z, folded at first: three small fields, each edited in place, a value written without its unit
 * where it is a plain number in the unit lengths are shown in. Each box is as wide as its value needs, shown whole
 * (never cut short with "…"): the three stand beside the label where they fit, else on the line under it across the
 * row, else each on a line of its own ([FoldedXyz]). A click on the label opens a full field for each, with its unit;
 * another folds them again.
 */
@Composable
fun XyzField(label: String, values: List<String>, check: (String) -> FieldCheck, onCommit: (Int, String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val title: @Composable () -> Unit = {
        Row(
            Modifier.labelWidth().pointerHoverIcon(PointerIcon.Hand).pointerTarget().clickable {
                open = !open
            }.testTag("$XYZ_FIELD:$label"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            val fold = if (open) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight
            Icon(fold, null, Modifier.padding(start = 2.dp).size(FOLD), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (open) {
        Row(Modifier.fillMaxWidth().padding(vertical = ROW_GAP), verticalAlignment = Alignment.CenterVertically) { title() }
        values.forEachIndexed { index, value -> NumberField(AXES[index], value, check, { onCommit(index, it) }) }
        return
    }
    // What each box needs to show its value whole, as a value's box shows it: to the document's places.
    val measurer = rememberTextMeasurer()
    val style = FieldLook().ofValue().style()
    val places = Units.decimals
    val shown = values.map { degreeSigned(bare(it)) }
    val wanted = remember(shown, style, places) {
        shown.map { measurer.measure(valueText(shownAt(it, places)), style, maxLines = 1, softWrap = false).size.width }
    }
    FoldedXyz(wanted, Modifier.fillMaxWidth().padding(vertical = ROW_GAP)) {
        title()
        values.forEachIndexed { index, value ->
            InlineValue(value, check, { onCommit(index, it) }, Modifier.testTag("$XYZ_FIELD:$label:${AXES[index]}"))
        }
    }
}

/**
 * Lays out a folded point's label, then its boxes, each given at least the room its value [wanted], in pixels, and its
 * box's insets: beside the label where all fit, else on one line under it, else each on a line of its own. Room left
 * over on a line is shared out alike, so the boxes fill it. Measured, never a fixed width, so no value is cut short.
 */
@Composable
private fun FoldedXyz(wanted: List<Int>, modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { parts, constraints ->
        val room = constraints.maxWidth
        val gap = GAP.roundToPx()
        val chrome = (FIELD_INSET * 2).roundToPx() + SLACK
        val label = parts.first().measure(Constraints())
        val boxes = parts.drop(1)
        val needs = wanted.map { it + chrome }
        val together = needs.sum() + gap * (needs.size - 1)
        val labelRoom = label.width + gap
        // Each line's boxes, by index, and the room that line gives them.
        val lines: List<Pair<List<Int>, Int>> = when {
            labelRoom + together <= room -> listOf(needs.indices.toList() to room - labelRoom)
            together <= room -> listOf(emptyList<Int>() to 0, needs.indices.toList() to room)
            else -> listOf(emptyList<Int>() to 0) + needs.indices.map { listOf(it) to room }
        }
        val placed = lines.map { (indices, width) ->
            val spare = (width - indices.sumOf { needs[it] } - gap * (indices.size - 1).coerceAtLeast(0)).coerceAtLeast(0)
            indices.map { at -> boxes[at].measure(Constraints.fixedWidth(minOf(width, needs[at] + spare / indices.size))) }
        }
        val heights = placed.mapIndexed { line, row -> maxOf(row.maxOfOrNull { it.height } ?: 0, if (line == 0) label.height else 0) }
        val height = heights.sum() + gap * (heights.size - 1)
        layout(room, height) {
            var y = 0
            placed.forEachIndexed { line, row ->
                if (line == 0) label.place(0, y + (heights[0] - label.height) / 2)
                // Boxes stand at the line's end, as every value does.
                var x = room - (row.sumOf { it.width } + gap * (row.size - 1).coerceAtLeast(0))
                row.forEach { box ->
                    box.place(x, y + (heights[line] - box.height) / 2)
                    x += box.width + gap
                }
                y += heights[line] + gap
            }
        }
    }
}

/**
 * One value of a folded point: shown [bare], edited as any value is, a bare number taken in the unit lengths are shown
 * in; its parameters' names links as in any value.
 */
@Composable
private fun InlineValue(definition: String, check: (String) -> FieldCheck, onCommit: (String) -> Unit, modifier: Modifier) {
    val edit = rememberValueEdit(definition, degreeSigned(bare(definition)), check, onCommit)
    ValueBox(edit, modifier, FieldLook(invalid = edit.result is FieldCheck.Invalid))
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

// A pixel or two more than a value measures, as its box's border and rounding take.
private const val SLACK = 2
