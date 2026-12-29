package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.Limits
import com.isycat.compose.ditto.PropertyRow
import dittocad.model.document.Document
import com.isycat.compose.ditto.NumberField as SharedNumberField

/**
 * How many places the document's sizes are shown to (regression case 317), one more or one fewer a click, from four, which
 * say a thou exactly (report 353), to the nanometre's six; each change one step of undo.
 */
@Composable
internal fun DecimalsRow(session: Session) {
    val limits = Limits(Document.DECIMALS.toDouble(), Document.MOST_DECIMALS.toDouble())
    PropertyRow(Language.spoken.decimals()) {
        SharedNumberField(
            session.document.decimals.toDouble(),
            { session.showDecimals(it.toInt()) },
            Language.spoken.decimals(),
            Modifier.weight(1f).testTag("$NUMBER_FIELD:${Language.spoken.decimals()}"),
            limits = limits,
            decimals = 0,
            steppers = true,
        )
    }
}

/** The document with its sizes shown to [places] after the point, within what a document may set. */
internal fun Session.showDecimals(places: Int) {
    val within = places.coerceIn(Document.DECIMALS, Document.MOST_DECIMALS)
    if (within != document.decimals) changeDocument(document.copy(decimals = within))
}
