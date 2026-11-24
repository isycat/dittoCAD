package dittocad.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * One item of a list the inspector shows, each deleted on its own (a face's adjustments): a bounded card, a shade above
 * the panel and outlined, headed by its [title] in the panel's own text colour, smaller than the list's [Heading], then
 * [subject], a link to what it adjusts, and an icon alone to delete it at the end of that row, then its own rows. Cards
 * stand a clear gap apart, so where one ends and the next begins is plain (reports 584, 672). Every such list goes
 * through this one, under a [Heading] that names the list.
 */
@Composable
fun InspectorItem(
    title: String,
    onDelete: () -> Unit,
    subject: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(ITEM_OUTLINE, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().padding(bottom = ITEM_GAP).testTag(INSPECTOR_ITEM),
    ) {
        Column(
            Modifier.padding(start = ITEM_PADDING, end = ITEM_PADDING, bottom = ITEM_PADDING),
            verticalArrangement = Arrangement.spacedBy(ITEM_ROW_GAP),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                FlowRow(
                    Modifier.weight(1f).testTag(ITEM_TITLE),
                    horizontalArrangement = Arrangement.spacedBy(TITLE_GAP),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    subject?.invoke()
                }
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

/** Marks the link in an item's title to what it adjusts. */
const val ITEM_LINK = "item-link"

// Between an item's own rows, inside its card, and after each card.
private val ITEM_ROW_GAP = 2.dp
private val ITEM_PADDING = 8.dp
private val ITEM_GAP = 10.dp
private val ITEM_OUTLINE = 1.dp
private val TITLE_GAP = 4.dp
