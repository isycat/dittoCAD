package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Tooltip
import com.isycat.compose.ditto.Icon as RowSymbol

/**
 * What a row of a tree says between its icon and its end: its [name], the [marks] of what it is besides after it, linked,
 * locked, imported, in that order, and under it a [note], in the error colour where it says what [failed].
 */
@Composable
internal fun RowScope.RowWords(
    name: @Composable () -> Unit,
    note: String? = null,
    failed: Boolean = false,
    marks: @Composable RowScope.() -> Unit = {},
) {
    val line = @Composable { room: Modifier ->
        Row(room, horizontalArrangement = Arrangement.spacedBy(MARK_GAP), verticalAlignment = Alignment.CenterVertically) {
            // The name gives way before the marks do.
            Box(Modifier.weight(1f, fill = false)) { name() }
            marks()
        }
    }
    // Most rows have no note, and none of them a column for it.
    if (note == null) return line(Modifier.weight(1f))
    Column(Modifier.weight(1f).padding(vertical = NOTE_ROOM)) {
        line(Modifier)
        RowNote(note, failed)
    }
}

/**
 * A row's name: one line, cut short where it is too long for the row, the whole of it then in its tooltip; muted
 * where it is [dim], and [slanted] where that is for being hidden or suppressed. A row never grows with its name (owner, 2026-11-20).
 */
@Composable
internal fun RowText(text: String, modifier: Modifier = Modifier, dim: Boolean = false, slanted: Boolean = dim) {
    var cut by remember(text) { mutableStateOf(false) }
    val name = @Composable {
        Text(
            text,
            style = Ditto.type.body,
            color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else LocalContentColor.current,
            fontStyle = if (slanted) FontStyle.Italic else null,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // Asked of its room, not of its layout: a text that reports that costs a row twice as much.
            modifier = Modifier.testTag(ROW_NAME).layout { text, room ->
                val placed = text.measure(room)
                cut = text.maxIntrinsicWidth(placed.height) > room.maxWidth
                layout(placed.width, placed.height) { placed.place(0, 0) }
            },
        )
    }
    Box(modifier) { if (cut) Tooltip(text) { name() } else name() }
}

/** Marks a row's name. */
const val ROW_NAME = "row-name"

/** What a row is, in a grey word at its right: an extrude, a sketch, a part. */
@Composable
internal fun RowKind(kind: String) = Text(
    kind,
    Modifier.padding(horizontal = TREE_GAP),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = Ditto.type.caption,
    maxLines = 1,
)

/** A small mark after a row's name, [caption] its tooltip; one that does something is [clicked]. */
@Composable
internal fun RowMark(icon: ImageVector, caption: String, modifier: Modifier = Modifier, clicked: (() -> Unit)? = null) = Tooltip(caption) {
    Box(modifier.then(if (clicked == null) Modifier else Modifier.clickable(onClick = clicked)), Alignment.Center) {
        Icon(iconPainter(icon), caption, Modifier.size(MARK), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * A button in a row: its fold arrow, its pencil, its eye. It never takes the keyboard, which the rows go by, so it has no
 * ring to show for it: a list makes three of these for each row that comes into view, and the ring is half of a button.
 */
@Composable
internal fun RowButton(icon: ImageVector, name: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    Tooltip(name, modifier) {
        Box(
            Modifier.size(ROW_BUTTON).alpha(if (enabled) 1f else UNUSABLE).clip(BUTTON_SHAPE).pointerTarget()
                .clickable(enabled, role = Role.Button, onClick = onClick),
            Alignment.Center,
        ) { RowSymbol(icon, name, size = BUTTON_ICON) }
    }

/** The shape of a picked row, [round] at its corners, all but square towards the rows picked [above] and [below] it. */
internal fun blockShape(round: Dp, above: Boolean, below: Boolean): Shape {
    val top = if (above) MET else round
    val foot = if (below) MET else round
    return RoundedCornerShape(top, top, foot, foot)
}

/**
 * What a row says under its name, why it failed, is paused or dimmed: one line, cut short where it is long, the whole of
 * it in its tooltip. A row never grows with what it says (regression case 694).
 */
@Composable
internal fun RowNote(text: String, failed: Boolean = false) {
    Tooltip(text) {
        Text(
            text,
            style = Ditto.type.caption,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(ROW_NOTE),
        )
    }
}

/** Marks a row's note. */
const val ROW_NOTE = "row-note"

/** Between a row's icon and what stands either side of it. */
internal val TREE_GAP = 6.dp

internal val ROW_ICON = 16.dp

/** The room a row's button takes, its eye the last column of the list. */
internal val ROW_BUTTON = 20.dp

/** After a row's end. */
internal val ROW_PADDING = 4.dp

private val MARK = 12.dp
private val BUTTON_ICON = 14.dp
private val BUTTON_SHAPE = RoundedCornerShape(6.dp)

/** How strongly a button that does nothing now is drawn. */
private const val UNUSABLE = 0.38f
private val MARK_GAP = 5.dp

/** Over and under a name with a note, so that the row is taller by the note alone. */
private val NOTE_ROOM = 3.dp

/** The corners of picked rows where they meet. */
private val MET = 2.dp
