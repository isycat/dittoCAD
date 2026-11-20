package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip

/**
 * A row's name: one line, cut short where it is too long for the row, the whole of it then in its tooltip. A row never
 * grows with its name (owner, 2026-11-20).
 */
@Composable
internal fun RowText(text: String, modifier: Modifier = Modifier, dim: Boolean = false) {
    var cut by remember(text) { mutableStateOf(false) }
    val name = @Composable {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { cut = it.hasVisualOverflow },
            modifier = Modifier.testTag(ROW_NAME),
        )
    }
    Box(modifier) { if (cut) HoverTooltip(tooltip = { Tip(text) }) { name() } else name() }
}

/** Marks a row's name. */
const val ROW_NAME = "row-name"

/**
 * What a row says under its name, why it failed, is paused or dimmed: one line, cut short where it is long, the whole of
 * it in its tooltip. A row never grows with what it says (owner report 694).
 */
@Composable
internal fun RowNote(text: String) {
    HoverTooltip(tooltip = { Tip(text) }) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(bottom = 4.dp).testTag(ROW_NOTE),
        )
    }
}

/** Marks a row's note. */
const val ROW_NOTE = "row-note"
