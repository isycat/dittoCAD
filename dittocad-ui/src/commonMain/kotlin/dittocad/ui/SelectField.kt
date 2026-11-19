package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdsClick
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * One selector for one thing (docs/ux-standards.md §13): a field, [label] beside it, showing [chosen] as [named] names
 * it; a click lists [options], the chosen one ticked, and where it takes a [pick] on the model, last, the row that waits
 * for one, which the field then says it does. No separate button and no row of pills beside it (report 672).
 */
@Composable
fun <T> SelectField(label: String, options: List<T>, chosen: T?, named: (T) -> String, pick: PickOnModel? = null, onChoose: (T) -> Unit) {
    var listing by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val shown = if (pick?.picking == true) pick.waiting else chosen?.let(named).orEmpty()
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LABEL_WIDTH))
        Box(Modifier.weight(1f)) {
            Surface(
                onClick = { listing = true },
                color = colors.surfaceContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().height(FIELD_HEIGHT).testTag("$SELECT_FIELD:$label").pointerTarget(),
            ) {
                Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        shown,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (pick?.picking == true) colors.primary else colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
                    if (options.isNotEmpty()) HorizontalDivider()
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

private val ARROW = 20.dp
