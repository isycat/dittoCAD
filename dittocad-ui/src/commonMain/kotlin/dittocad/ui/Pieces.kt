package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto

/** The pieces of a list, each what [pieces] draws in it, close together on one raised ground. */
@Composable
internal fun Pieces(pieces: List<@Composable ColumnScope.() -> Unit>, modifier: Modifier = Modifier) =
    Column(modifier, Arrangement.spacedBy(2.dp)) {
        pieces.forEachIndexed { at, piece ->
            Column(Modifier.fillMaxWidth().background(Ditto.raised, pieceShape(at == 0, at == pieces.lastIndex)), content = piece)
        }
    }

/** [content] as one of a list's [Pieces]. */
internal fun piece(content: @Composable ColumnScope.() -> Unit): @Composable ColumnScope.() -> Unit = content

/** One line of a piece: as tall as every list's pieces, its parts in the same places in each. */
@Composable
internal fun PieceLine(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) = Row(
    modifier.fillMaxWidth().heightIn(min = Ditto.sizes.item).padding(start = PIECE_INSET, end = 4.dp),
    Arrangement.spacedBy(6.dp),
    Alignment.CenterVertically,
    content,
)

/** What a piece holds under its line, its rows on the panel's grid. */
@Composable
internal fun PieceRows(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().padding(start = PIECE_INSET, end = PIECE_INSET, bottom = PIECE_FOOT),
    Arrangement.spacedBy(Ditto.sizes.gap),
    content = content,
)

/** The shape of a list's piece: rounder at the list's two ends than between its pieces. */
internal fun pieceShape(first: Boolean, last: Boolean): Shape {
    val (top, foot) = listOf(first, last).map { if (it) 12.dp else 4.dp }
    return RoundedCornerShape(top, top, foot, foot)
}

internal val PIECE_INSET = 12.dp

/** The room a value has in a piece, after what it sizes. */
internal val PIECE_VALUE = 72.dp
private val PIECE_FOOT = 8.dp
