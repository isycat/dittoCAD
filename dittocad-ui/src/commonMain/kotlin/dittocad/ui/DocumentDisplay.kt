package dittocad.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dittocad.model.document.Document

/**
 * How many places the document's sizes are shown to (owner report 317), one more or one fewer a click, from four, which
 * say a thou exactly (report 353), to the nanometre's six; each change one step of undo.
 */
@Composable
internal fun DecimalsRow(session: Session) {
    val places = session.document.decimals
    Row(verticalAlignment = Alignment.CenterVertically) {
        // The count and its buttons stand at the row's end, as every value does.
        FieldLabel(Language.spoken.decimals(), Modifier.weight(1f))
        PanelButton(Icons.Outlined.Remove, Language.spoken.fewerDecimals(), enabled = places > Document.DECIMALS) {
            session.showDecimals(places - 1)
        }
        Text("$places", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 8.dp))
        PanelButton(Icons.Outlined.Add, Language.spoken.moreDecimals(), enabled = places < Document.MOST_DECIMALS) {
            session.showDecimals(places + 1)
        }
    }
}

/** The document with its sizes shown to [places] after the point, within what a document may set. */
internal fun Session.showDecimals(places: Int) {
    val within = places.coerceIn(Document.DECIMALS, Document.MOST_DECIMALS)
    if (within != document.decimals) changeDocument(document.copy(decimals = within))
}
