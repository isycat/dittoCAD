package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/*
 * The frame every dialog stands in (docs/ux-standards.md, Dialogs): its title and close button at the top and its
 * buttons at the bottom always whole; what lies between takes the room left and scrolls when there is too little.
 * A dialog's button never squashes, whatever the window's size (owner, 2026-11-26).
 */

/** A dialog's frame: [title] with a close button that [close]s, [content] between, and [buttons] beneath, at the end. */
@Composable
fun DialogFrame(
    title: String,
    close: () -> Unit,
    closeTitle: String = Language.spoken.close(),
    buttons: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = Column {
    Row(
        Modifier.fillMaxWidth().height(DIALOG_TITLE_HEIGHT).padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        PanelButton(Icons.Outlined.Close, closeTitle, onClick = close)
    }
    // Measured after the title and the buttons, with what room they leave: it scrolls rather than squash them.
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp)) {
        content()
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        content = buttons,
    )
}

/** A dialog's button: [text] alone, filled where it is the dialog's [primary] act, always its full height. */
@Composable
fun DialogButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true) {
    val whole = modifier.pointerTarget().requiredHeightIn(min = ButtonDefaults.MinHeight)
    // Cornered as every other button of the app is, never a pill of its own (owner, 2026-12-01).
    val shape = MaterialTheme.shapes.small
    if (primary) {
        Button(onClick = onClick, enabled = enabled, modifier = whole, shape = shape) { Text(text) }
    } else {
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = whole, shape = shape) { Text(text) }
    }
}

internal val DIALOG_TITLE_HEIGHT = 30.dp
