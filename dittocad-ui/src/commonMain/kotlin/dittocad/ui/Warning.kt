package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.MenuLine
import com.isycat.compose.ditto.MenuNote
import com.isycat.compose.ditto.Side
import dittocad.model.evaluation.Collision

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
 * The document's warnings, largest overlap first, those not yet measured after in the order found: where parts collide (but those whose overlaps are ignored), and the pairs
 * of parts not compared, still or because the kernel could not, and the features paused on a face gone. Warnings are never written on the model; they wait
 * behind the warning sign at the view's foot (report 573).
 */
internal fun Session.warnings(): List<Warning> =
    collisions().sortedWith(LARGEST_MEASURED_FIRST).map { collision -> Warning(collisionInWords(collision)) { showCollision(collision) } } +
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
        if (open) {
            OpenMenu({ open = false }, WARNINGS_MENU, Side.Above) {
                warnings.map(::menuItemOf) + if (thinner.isEmpty()) {
                    emptyList()
                } else {
                    listOf(MenuLine, MenuNote(thinnerInWords(thinner.size, session.document.overlapThreshold))) +
                        session.thinnerRows().map(::menuItemOf)
                }
            }
        }
    }
}

/** [warning] in the list: what it is about, and what of it in quieter words after that. */
private fun menuItemOf(warning: Warning) =
    MenuItem(warning.about, enabled = warning.pick != null, detail = warning.what.orEmpty(), about = warning.words) {
        warning.pick?.invoke()
    }

/** How many overlaps are not warned of for being no thicker than the document's overlap warning threshold, [threshold]. */
internal fun thinnerInWords(count: Int, threshold: String): String =
    "${if (count == 1) "1 overlap" else "$count overlaps"} no thicker than the $OVERLAP_THRESHOLD, $threshold"

/** Marks the warning sign, and the list of warnings it opens, its rows by their place in it: `warnings-menu:0`. */
const val WARNINGS = "warnings"
const val WARNINGS_MENU = "warnings-menu"

/** What the warning sign is called. */
val WARNINGS_TITLE: String get() = Language.spoken.warnings()

private val WARNING_ICON = 15.dp

// Collisions by volume, the largest first, those not yet measured after them, each kept in its place among its kind.
private val LARGEST_MEASURED_FIRST = compareBy<Collision> { it.volume.isNaN() }.thenByDescending { it.volume }
