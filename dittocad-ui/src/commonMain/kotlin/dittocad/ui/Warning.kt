package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip

/**
 * Something the user may want to know of where nothing failed, in [words]: two parts that overlap, a pair of parts not
 * compared. Picking one does [pick] where it is somewhere on the model: picks what it is about, draws it and frames it.
 */
internal class Warning(val words: String, val pick: (() -> Unit)? = null) {
    // What it is about, on the list's first line, and what of it, on the second: the parts, then how much they overlap.
    private val parted = SAYS.firstNotNullOfOrNull { says -> words.indexOf(says).takeIf { it > 0 } }

    /** What the warning is about, as its row's first line says it. */
    val about: String get() = parted?.let { words.substring(0, it) } ?: words

    /** What of it, as its row's second line says it; null where one line says it all. */
    val what: String? get() = parted?.let { words.substring(it + 1) }

    private companion object {
        // Where a warning's words go on from what it is about to what of it.
        val SAYS = listOf(" overlap by ", " could not be compared")
    }
}

/**
 * The document's warnings, largest overlap first: where parts collide (but those whose overlaps are ignored), and the pairs
 * of parts not compared, still or because the kernel could not, and the features paused on a face gone. Warnings are never written on the model; they wait
 * behind the warning sign at the view's foot (report 573).
 */
internal fun Session.warnings(): List<Warning> =
    collisions().sortedByDescending { it.volume }.map { collision -> Warning(collisionInWords(collision)) { showCollision(collision) } } +
        listOfNotNull(stillComparing()?.let(::Warning)) + notCompared().map(::Warning) + pausedWarnings()

/**
 * The overlaps no thicker than the document's overlap warning threshold, largest first, each named by its two parts as a
 * warning is, and picked as one is: no warnings, so not counted on the sign, but listed under their count at its foot.
 */
internal fun Session.thinnerRows(): List<Warning> = thinnerOverlaps().map { collision ->
    Warning(collisionInWords(collision)) { showCollision(collision) }
}

/**
 * The warning sign and how many warnings there are, at the left of the view's foot beside the status, only where there
 * are any: overlaps ignored or no thicker than the threshold are no warnings, so they alone never show the sign. A click
 * lists the warnings, and picking one does what it does ([Warning.pick]); the overlaps not warned of are counted at the
 * list's foot, those no thicker than the threshold listed there by their parts too.
 */
@Composable
internal fun WarningsSign(session: Session) {
    val warnings = session.warnings()
    if (warnings.isEmpty()) return
    val ignored = session.ignoredCollisions()
    val thinner = session.thinnerOverlaps()
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box {
        Row(
            Modifier.pointerTarget().clickable { open = true }.padding(end = 8.dp).testTag(WARNINGS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.WarningAmber, WARNINGS_TITLE, Modifier.size(WARNING_ICON), tint = WarningColour)
            Text(
                "${warnings.size}",
                style = MaterialTheme.typography.bodySmall.copy(shadow = halo(colors.background)),
                color = WarningColour,
                modifier = Modifier.padding(start = 3.dp),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = {
            open = false
        }, modifier = Modifier.testTag(WARNINGS_MENU)) {
            ClosesOnEscape { open = false }
            warnings.forEach { warning ->
                WarningRow(warning) {
                    open = false
                    warning.pick?.invoke()
                }
            }
            if (ignored > 0) {
                Caption(ignoredInWords(ignored), Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            }
            if (thinner.isNotEmpty()) {
                Caption(
                    thinnerInWords(thinner.size, session.document.overlapThreshold),
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
                session.thinnerRows().forEach { overlap ->
                    WarningRow(overlap) {
                        open = false
                        overlap.pick?.invoke()
                    }
                }
            }
        }
    }
}

/**
 * One warning in the list: what it is about on one line, what of it under that, each cut short with an ellipsis where
 * the list is too narrow for it, never wrapped (a part's name from a file can run to a hundred letters).
 */
@Composable
private fun WarningRow(warning: Warning, onClick: () -> Unit) = HoverTooltip(tooltip = { Tip(warning.words) }) {
    WarningItem(warning, onClick)
}

// A warning's row, as tall as its two lines: a menu item grows with what it holds (owner report 619: rows chopped up).
@Composable
private fun WarningItem(warning: Warning, onClick: () -> Unit) = DropdownMenuItem(
    text = {
        Column {
            Text(warning.about, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            warning.what?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    },
    onClick = onClick,
    enabled = warning.pick != null,
    modifier = Modifier.width(WARNINGS_WIDTH).pointerTarget().testTag(WARNING_ROW),
)

/** How many overlaps are not warned of, said at the foot of the warnings. */
internal fun ignoredInWords(count: Int): String =
    "${if (count == 1) "1 overlap" else "$count overlaps"} not warned of: a part of each has $IGNORE_OVERLAPS on"

/** How many overlaps are not warned of for being no thicker than the document's overlap warning threshold, [threshold]. */
internal fun thinnerInWords(count: Int, threshold: String): String =
    "${if (count == 1) "1 overlap" else "$count overlaps"} no thicker than the $OVERLAP_THRESHOLD, $threshold"

/** Marks the warning sign, and the list of warnings it opens. */
const val WARNINGS = "warnings"
const val WARNINGS_MENU = "warnings-menu"
const val WARNING_ROW = "warning-row"

/** What the warning sign is called. */
const val WARNINGS_TITLE = "Warnings"

private val WARNING_ICON = 15.dp
private val WARNINGS_WIDTH = 420.dp
