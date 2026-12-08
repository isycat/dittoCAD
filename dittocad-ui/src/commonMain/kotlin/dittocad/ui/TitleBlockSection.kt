package dittocad.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dittocad.model.document.Drawing
import dittocad.model.document.TitleBlock

/** Marks a field of a drawing's title block, by its label. */
const val TITLE_FIELD = "title-field"

/** What the user writes in [drawing]'s title block, each line changed as one edit by [change]. */
@Composable
fun TitleBlockSection(drawing: Drawing, change: ((Drawing) -> Drawing) -> Unit) {
    Heading(Language.spoken.titleBlock())
    val block = drawing.titleBlock
    val lines: List<Triple<String, String, (TitleBlock, String) -> TitleBlock>> = listOf(
        Triple(Language.spoken.number(), block.number) { was, text -> was.copy(number = text) },
        Triple(Language.spoken.revision(), block.revision) { was, text -> was.copy(revision = text) },
        Triple(Language.spoken.date(), block.date) { was, text -> was.copy(date = text) },
        Triple(Language.spoken.drawnBy(), block.drawnBy) { was, text -> was.copy(drawnBy = text) },
        Triple(Language.spoken.approvedBy(), block.approvedBy) { was, text -> was.copy(approvedBy = text) },
        Triple(Language.spoken.material(), block.material) { was, text -> was.copy(material = text) },
    )
    lines.forEach { (label, text, written) ->
        TextLine(label, text) { next -> change { it.copy(titleBlock = written(it.titleBlock, next)) } }
    }
}

/** A line of text the user writes, which may be left blank: taken on Enter or when the field is left, put back on Escape. */
@Composable
private fun TextLine(label: String, text: String, onTake: (String) -> Unit) {
    var typed by remember(text) { mutableStateOf(text) }
    fun take() {
        if (typed.trim() != text) onTake(typed.trim()) else typed = text
    }
    val keys = Modifier.valueKeys(LocalHome.current, take = { take() }, putBack = { typed = text })
    var focused by remember { mutableStateOf(false) }
    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        FieldLabel(label)
        Field(
            typed,
            { typed = it },
            Modifier.weight(1f).then(keys).testTag("$TITLE_FIELD:$label").onFocusChanged { state ->
                if (focused && !state.isFocused) take()
                focused = state.isFocused
            },
        )
    }
}
