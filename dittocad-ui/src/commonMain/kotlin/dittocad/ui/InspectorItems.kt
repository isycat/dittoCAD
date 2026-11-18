package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * One item of a list the inspector shows, each deleted on its own (a volume's face edits): its [title] heads it, with
 * an icon alone to delete it at the end of that row, then its own rows close together; items stand a clear gap apart,
 * and from what the section shows after them (report 584). Every such list goes through this one.
 */
@Composable
fun InspectorItem(title: String, onDelete: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = ITEM_GAP).testTag(INSPECTOR_ITEM),
        verticalArrangement = Arrangement.spacedBy(ITEM_ROW_GAP),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Caption(title, Modifier.weight(1f))
            PanelButton(Icons.Outlined.Delete, DELETE_TITLE, modifier = Modifier.testTag(ITEM_DELETE), onClick = onDelete)
        }
        content()
    }
}

/** Marks each item of an inspector list, and its delete button. */
const val INSPECTOR_ITEM = "inspector-item"
const val ITEM_DELETE = "item-delete"

// Between an item's own rows, and after each item.
private val ITEM_ROW_GAP = 2.dp
private val ITEM_GAP = 12.dp
