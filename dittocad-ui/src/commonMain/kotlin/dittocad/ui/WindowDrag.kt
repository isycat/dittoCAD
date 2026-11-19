package dittocad.ui

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import com.isycat.compose.components.ScrollHintDefaults
import com.isycat.compose.components.inFrameOfItsOwn
import kotlin.math.min

/**
 * Where the pointer is while a drag of anything is under way in the window, a row carried, a handle, a slider; null
 * while none is. Every list that scrolls reads it ([scrollsWhileDragging]), so a drag held at a list's end scrolls it,
 * whatever is dragged and wherever the drag began (owner, 2026-11-19).
 */
class WindowDrag {
    var at: Offset? by mutableStateOf(null)
        internal set
}

/** The window's drag, where one is followed. */
val LocalWindowDrag = staticCompositionLocalOf<WindowDrag?> { null }

/**
 * Follows every drag in what this modifies into [drag]: before what is dragged sees the pointer, so a drag that something
 * takes for its own is followed too. A press becomes a drag once it moves past the touch slop.
 */
@Composable
fun Modifier.followsDrags(drag: WindowDrag): Modifier {
    val slop = LocalViewConfiguration.current.touchSlop
    return pointerInput(drag, slop) {
        awaitPointerEventScope {
            var from: Offset? = null
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull() ?: continue
                when {
                    !change.pressed -> {
                        from = null
                        drag.at = null
                    }
                    from == null -> from = change.position
                    drag.at != null || (change.position - from).getDistance() > slop -> drag.at = change.position
                }
            }
        }
    }
}

/**
 * Scrolls [state] while a drag ([LocalWindowDrag]) is held over either end of what this modifies, along [orientation]:
 * over the arrow there or the faded band it stands in. It starts slowly and goes faster the longer the drag stays, and
 * stops as the drag leaves the end, ends, or the list can go no further. One way for every list, so each scrolls alike.
 */
@Composable
fun Modifier.scrollsWhileDragging(state: ScrollableState, orientation: Orientation = Orientation.Vertical): Modifier {
    val drag = LocalWindowDrag.current ?: return this
    var bounds by remember { mutableStateOf(Rect.Zero) }
    val reach = with(LocalDensity.current) { ScrollHintDefaults.FadeHeight.toPx() }
    val way by remember(drag, state, orientation, reach) {
        derivedStateOf { endHeld(drag.at, bounds, orientation, reach, state) }
    }
    LaunchedEffect(way) {
        val sign = way.takeIf { it != 0 } ?: return@LaunchedEffect
        inFrameOfItsOwn()
        var last = withFrameNanos { it }
        val start = last
        while (true) {
            val now = withFrameNanos { it }
            val held = (now - start) / NANOS
            val speed = min(DRAG_SCROLL_START * (1f + DRAG_SCROLL_GROWTH * held * held), DRAG_SCROLL_MOST)
            state.scrollBy(sign * speed * (now - last) / NANOS)
            last = now
        }
    }
    return onGloballyPositioned { bounds = it.boundsInRoot() }
}

/** Which way a drag at [at] holds what lies in [bounds] scrolling: -1 at its start, 1 at its end, 0 elsewhere. */
internal fun endHeld(at: Offset?, bounds: Rect, orientation: Orientation, reach: Float, state: ScrollableState): Int {
    if (at == null || !bounds.contains(at)) return 0
    val (along, from, to) = if (orientation == Orientation.Vertical) {
        Triple(at.y, bounds.top, bounds.bottom)
    } else {
        Triple(at.x, bounds.left, bounds.right)
    }
    val band = min(reach, (to - from) / 2)
    return when {
        along < from + band && state.canScrollBackward -> -1
        along > to - band && state.canScrollForward -> 1
        else -> 0
    }
}

private const val NANOS = 1_000_000_000f

// How fast a drag held at a list's end scrolls it, in pixels a second: as it starts, how much faster each second held
// makes it (squared, so it gathers pace), and the fastest it goes.
private const val DRAG_SCROLL_START = 240f
private const val DRAG_SCROLL_GROWTH = 2f
private const val DRAG_SCROLL_MOST = 6000f
