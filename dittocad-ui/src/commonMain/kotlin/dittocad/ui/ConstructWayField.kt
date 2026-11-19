package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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

/** Marks the construction tool's way field, and each row of its list, before the row's name. */
const val CONSTRUCT_WAY = "construct-way"

/** The row of the way field that leaves the way to what is picked. */
const val AUTOMATIC_WAY = "Automatic"

/**
 * The method of the construction tool open (docs/ux-standards.md §3): a field that lists every method of its tool, each
 * with its letter underlined, the letter pressed in the tool choosing it as a click on the row does, and Automatic first,
 * the method inferred from what is picked, named beside it once the picks place something.
 */
@Composable
fun ConstructWayField(session: Session, tool: ConstructTool) {
    var listing by remember { mutableStateOf(false) }
    val shown = tool.chosen?.title ?: tool.shown?.let { "$AUTOMATIC_WAY: ${it.title}" } ?: AUTOMATIC_WAY
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(WAY_LABEL, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LABEL_WIDTH))
        Box(Modifier.weight(1f)) {
            Surface(
                onClick = { listing = true },
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().height(FIELD_HEIGHT).testTag(CONSTRUCT_WAY).pointerTarget(),
            ) {
                Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        shown,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.Outlined.ArrowDropDown, null, Modifier.size(ARROW))
                }
            }
            DropdownMenu(expanded = listing, onDismissRequest = { listing = false }) {
                ClosesOnEscape({ listing = false }) { keys -> session.wayKey(keys).also { if (it) listing = false } }
                WayRow(AUTOMATIC_WAY, tool.chosen == null) {
                    listing = false
                    session.chooseWay(null)
                }
                tool.tool.ways.forEach { way ->
                    WayRow(way.marked, tool.chosen == way) {
                        listing = false
                        session.chooseWay(way)
                    }
                }
            }
        }
    }
}

/** A row of the way field's list: [marked], its letter underlined, lit where it is the one [chosen]. */
@Composable
private fun WayRow(marked: String, chosen: Boolean, onClick: () -> Unit) = DropdownMenuItem(
    text = { Text(underlinedMark(marked), style = MaterialTheme.typography.bodyMedium) },
    onClick = onClick,
    modifier = Modifier.testTag("$CONSTRUCT_WAY:${marked.replace("&", "")}").height(MENU_ITEM_HEIGHT).pointerTarget(),
    trailingIcon = if (chosen) {
        { Icon(Icons.Outlined.Check, null, Modifier.size(MENU_ICON)) }
    } else {
        null
    },
)

private const val WAY_LABEL = "Method"
private val ARROW = 20.dp
