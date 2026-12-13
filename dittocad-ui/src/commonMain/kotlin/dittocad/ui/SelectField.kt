package dittocad.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdsClick
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * One selector for one thing (docs/ux-standards.md §13): a field, [label] beside it, showing [chosen] whole as [named]
 * names it, on more lines where it is long; a click lists [options], the chosen one ticked, and where it takes a [pick]
 * on the model, last, the row that waits for one, which the field then says it does. No separate button and no row of pills beside it (report 672).
 */
@Composable
fun <T> SelectField(label: String, options: List<T>, chosen: T?, named: (T) -> String, pick: PickOnModel? = null, onChoose: (T) -> Unit) {
    var listing by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val shown = if (pick?.picking == true) pick.waiting else chosen?.let(named).orEmpty()
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        FieldLabel(label)
        Box(Modifier.weight(1f)) {
            Surface(
                onClick = { listing = true },
                color = FieldFill,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().heightIn(min = FIELD_HEIGHT).testTag("$SELECT_FIELD:$label").pointerTarget(),
            ) {
                // What is chosen is shown whole: a name longer than the field wraps onto another line, never cut short.
                Row(Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        shown,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (pick?.picking == true) colors.primary else colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.Outlined.ArrowDropDown, null, Modifier.size(ARROW))
                }
            }
            DropdownMenu(expanded = listing, onDismissRequest = { listing = false }) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(named(option), style = MaterialTheme.typography.bodyMedium) },
                        leading = option == chosen && pick?.picking != true,
                        tag = "$SELECT_OPTION:${named(option)}",
                    ) {
                        listing = false
                        onChoose(option)
                    }
                }
                pick?.let { onModel ->
                    if (options.isNotEmpty()) Rule(Modifier.padding(vertical = 4.dp))
                    DropdownMenuItem(
                        text = { Text(onModel.title, style = MaterialTheme.typography.bodyMedium) },
                        leadingIcon = { Icon(Icons.Outlined.AdsClick, null, Modifier.size(ARROW)) },
                        onClick = {
                            listing = false
                            if (!onModel.picking) onModel.toggle()
                        },
                        modifier = Modifier.testTag("$SELECT_OPTION:${onModel.title}").pointerTarget(),
                    )
                }
            }
        }
    }
}

/**
 * One reference picked on the model, as every CAD's selection box is (a face rotation's axis): a field, [label] beside
 * it, showing [shown] whole, what is picked; a click on it waits for a pick on the model, the field outlined in the
 * accent and saying what it waits for, and another click, Escape or the pick ends that. No list to choose from: what it
 * references is picked where it is. [under] holds buttons for what has no place to pick on the model, as the model's
 * axes, under the label, so the field keeps the row's room for what it shows.
 */
@Composable
fun PickField(label: String, shown: String, pick: PickOnModel, under: (@Composable RowScope.() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = ROW_GAP), verticalAlignment = Alignment.CenterVertically) {
        if (under == null) {
            FieldLabel(label)
        } else {
            Column(Modifier.labelWidth()) {
                RowLabel(label)
                Row(content = under)
            }
        }
        Surface(
            onClick = pick.toggle,
            color = FieldFill,
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, if (pick.picking) colors.primary else Color.Transparent),
            modifier = Modifier.weight(1f).heightIn(min = FIELD_HEIGHT).testTag("$PICK_FIELD:$label").pointerTarget(),
        ) {
            Row(Modifier.padding(start = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.AdsClick,
                    null,
                    Modifier.padding(end = 6.dp).size(PICK_ICON),
                    tint = if (pick.picking) colors.primary else colors.onSurfaceVariant,
                )
                Text(
                    if (pick.picking) pick.waiting else shown,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (pick.picking) colors.primary else colors.onSurface,
                    modifier = Modifier.weight(1f).padding(end = 6.dp),
                )
            }
        }
    }
}

/** A row of a select field's list, ticked where [leading]. */
@Composable
private fun DropdownMenuItem(text: @Composable () -> Unit, leading: Boolean, tag: String, onClick: () -> Unit) = DropdownMenuItem(
    text = text,
    leadingIcon = { Box(Modifier.size(ARROW)) { if (leading) Icon(Icons.Outlined.Check, null, Modifier.size(ARROW)) } },
    onClick = onClick,
    modifier = Modifier.testTag(tag).pointerTarget(),
)

/** Marks a select field, after its label, and each row of its list, after the row's name. */
const val SELECT_FIELD = "select-field"
const val SELECT_OPTION = "select-option"

/** Marks a pick field, after its label. */
const val PICK_FIELD = "pick-field"

private val ARROW = 20.dp
private val PICK_ICON = 16.dp
