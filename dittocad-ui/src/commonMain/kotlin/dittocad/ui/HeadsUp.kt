package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import dittocad.numbers.Notation

/** Marks the heads-up readout. */
const val HEADS_UP = "heads-up"

/**
 * What an interaction under way has to say, large, at one fixed heads-up place at the top of the viewport, gone when
 * it ends (docs/interface-design.md, Principles): how far a held handle has moved its face, signed, with how it snaps
 * while a key changes that; or, while a handle waits for a target, the size the pointer would give it.
 */
@Composable
fun HeadsUp(session: Session, modifier: Modifier) {
    val view = session.view
    val dragging = view.dragging
    val reaching = view.reaching
    when {
        dragging != null -> Readout(
            signed(dragging.change),
            when (dragging.snap) {
                Snap.ZOOM -> null
                Snap.LARGE -> "large steps"
                Snap.NONE -> "no snapping"
            },
            modifier,
        )
        reaching != null -> reaching.toward?.takeIf { it.reachable }?.let { Readout(sizeText(reaching.handle, it.length), null, modifier) }
    }
}

/** A change written with its sign, as +12 or −3; no change as 0. */
fun signed(change: Double): String {
    val size = Notation.ON_MODEL.length(kotlin.math.abs(change))
    return when {
        size == Notation.ON_MODEL.length(0.0) -> size
        change > 0 -> "+$size"
        else -> "\u2212$size"
    }
}

/** A size as a handle shows it: a radius with its R, any other length as it is. */
fun sizeText(handle: Handle, length: Double): String = (if (handle.axis != null) "R " else "") + Notation.ON_MODEL.length(length)

@Composable
private fun Readout(value: String, note: String?, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val shadow = halo(colors.background)
    Column(modifier.testTag(HEADS_UP), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineMedium.copy(shadow = shadow), color = colors.primary)
        note?.let { Text(it, style = MaterialTheme.typography.labelMedium.copy(shadow = shadow), color = colors.onSurfaceVariant) }
    }
}
