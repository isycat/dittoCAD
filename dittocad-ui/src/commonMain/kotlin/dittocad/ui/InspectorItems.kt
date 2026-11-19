package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * One item of a list the inspector shows, each deleted on its own (a volume's face changes): a bounded card, a shade
 * above the panel, headed by its [title] in the panel's own text colour, with an icon alone to delete it at the end of
 * that row, then its own rows; cards stand a clear gap apart, so where one ends and the next begins is plain (reports
 * 584, 672). Every such list goes through this one, under a [Heading] that names the list.
 */
@Composable
fun InspectorItem(title: String, onDelete: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().padding(bottom = ITEM_GAP).testTag(INSPECTOR_ITEM),
    ) {
        Column(
            Modifier.padding(start = ITEM_PADDING, end = ITEM_PADDING, bottom = ITEM_PADDING),
            verticalArrangement = Arrangement.spacedBy(ITEM_ROW_GAP),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).testTag(ITEM_TITLE),
                )
                PanelButton(Icons.Outlined.Delete, DELETE_TITLE, modifier = Modifier.testTag(ITEM_DELETE), onClick = onDelete)
            }
            content()
        }
    }
}

/** Marks each item of an inspector list, its title and its delete button. */
const val INSPECTOR_ITEM = "inspector-item"
const val ITEM_TITLE = "item-title"
const val ITEM_DELETE = "item-delete"

// Between an item's own rows, inside its card, and after each card.
private val ITEM_ROW_GAP = 2.dp
private val ITEM_PADDING = 8.dp
private val ITEM_GAP = 8.dp
