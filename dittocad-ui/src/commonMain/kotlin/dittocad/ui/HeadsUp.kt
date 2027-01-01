package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Icon
import dittocad.code.units.Dimension

/** Marks the heads-up readout. */
const val HEADS_UP = "heads-up"

/**
 * What a drag under way has changed, large, at one fixed heads-up place at the top of the viewport, gone when it ends
 * (docs/interface-design.md, Principles): how far a held handle has moved its face, signed, with how it snaps while a
 * key changes that; and in the same place the questions the app asks and the name of what it chose. What a tool waits
 * for is its panel's to say, and why an edit was refused a failure's.
 */
@Composable
fun HeadsUp(session: Session, modifier: Modifier, told: (Notice) -> Unit = {}) {
    val view = session.view
    val dragging = view.dragging
    AskedQuestions(session, modifier, told)
    when {
        view.sketch.typed != null -> Unit
        // A locked parameter's handle held: its size stays, and the place says so with the lock.
        dragging?.handle?.locked != null -> Readout(
            "${dragging.handle.locked} = ${sizeText(dragging.handle, dragging.length)}",
            Language.spoken.lockedLetGoToUnlockIt(),
            modifier,
            locked = true,
        )
        dragging != null -> Readout(
            dragging.all.joinToString("  ", transform = ::changeSaid),
            when (dragging.snap) {
                Snap.ZOOM -> null
                Snap.LARGE -> Language.spoken.largeSteps()
                Snap.NONE -> Language.spoken.noSnapping()
            },
            modifier,
        )
        view.images.carried?.said != null -> Readout(checkNotNull(view.images.carried?.said), null, modifier)
        view.partDragSays != null -> checkNotNull(view.partDragSays).let { (said, note) -> Readout(said, note, modifier) }
        session.question(told) == null -> {
            view.announced?.let { Pulse(view, it, modifier) }
                ?: session.groupShown?.let { GroupName(session, it, modifier) }
        }
    }
}

/** What a ring of the move tool clicked waits for, with its angle open to type. */
val PICK_TURN_LINE: String get() = Language.spoken.pickAnEdgeARoundFace()

/** What the rotate tool says while it waits for the line to rotate about. */
val PICK_AXIS_LINE: String get() = Language.spoken.clickAnEdgeARoundFace()

/** What point to point waits for: the point to move, then where it goes. */
val PICK_FROM: String get() = Language.spoken.pickThePointToMove()
val PICK_TO: String get() = Language.spoken.pickWhereItGoes()

/** What Set origin waits for: where the origin goes, nothing moved. */
val PICK_ORIGIN: String get() = Language.spoken.clickWhereItsOriginGoesNothing()
val PICK_PIVOT_POINT: String get() = Language.spoken.clickThePointToRotateAbout()

/** What the heads-up place says of [drag]: how far it has gone, an angle's as an angle; of a count or a scale, what it is now. */
internal fun changeSaid(drag: LiveDrag): String = when {
    drag.handle.ring -> signedAngle(drag.change)
    drag.handle.dimension == Dimension.NONE -> drag.handle.written(drag.length)
    else -> signed(drag.change)
}

/** A change written with its sign and unit, as +12 mm or −3 mm; no change as 0 mm. */
fun signed(change: Double): String = signed(change, Units.shown::length)

/** An angle of [degrees], written with its sign, as every angle over the model is: +15° or −15°; none as 0°. */
internal fun signedAngle(degrees: Double): String = signed(degrees) { startingAngle(it * RADIANS_PER_DEGREE) }

private fun signed(change: Double, written: (Double) -> String): String {
    val size = written(kotlin.math.abs(change))
    return when {
        size == written(0.0) -> size
        change > 0 -> "+$size"
        else -> "\u2212$size"
    }
}

/** A size as a handle shows it: a radius with its R, any other length as it is. */
fun sizeText(handle: Handle, length: Double): String = if (handle.ring) {
    signedAngle(length)
} else {
    handle.says?.invoke(length)
        ?: ((if (handle.axis != null) "R " else "") + Units.onModel.length(length))
}

@Composable
private fun Readout(value: String, note: String?, modifier: Modifier, locked: Boolean = false) {
    val colors = Ditto.colors
    val shadow = halo(colors.surface)
    Column(modifier.testTag(HEADS_UP), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (locked) {
                Icon(
                    Icons.Outlined.Lock,
                    null,
                    Modifier.padding(end = 6.dp),
                    size = 28.dp,
                    tint = colors.onSurface,
                )
            }
            Text(value, style = Ditto.type.headsUp.copy(shadow = shadow), color = colors.onSurface)
        }
        note?.let { Text(it, style = Ditto.type.caption.copy(shadow = shadow), color = colors.onSurfaceVariant) }
    }
}
