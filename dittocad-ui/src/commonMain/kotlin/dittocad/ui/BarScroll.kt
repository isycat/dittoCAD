package dittocad.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.ScrollHintDefaults
import kotlinx.coroutines.launch

/**
 * The faded ends of a horizontal scrollable, as [ScrollHints] has for a vertical one: place it after the scrolling content
 * in the same [Box], whose size should be the scrolling viewport's. Each end shows only while there's more that way, an
 * arrow over the fade; a click scrolls by [step], never more than the viewport less both ends. The wheel turned over
 * the row scrolls it along, as a toolbar's does.
 */
@Composable
fun BoxScope.HorizontalScrollHints(
    state: ScrollableState,
    modifier: Modifier = Modifier,
    fadeColor: Color = MaterialTheme.colorScheme.surface,
    step: Dp = ScrollHintDefaults.Step,
) {
    val scope = rememberCoroutineScope()
    var viewport by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val stepPx = with(density) {
        val cap = viewport - 2 * ScrollHintDefaults.FadeHeight.toPx()
        if (cap > 0f) minOf(step.toPx(), cap) else step.toPx()
    }
    Spacer(Modifier.matchParentSize().onSizeChanged { viewport = it.width })
    val measured = viewport > 0
    listOf(false, true).forEach { forward ->
        AnimatedVisibility(
            measured && if (forward) state.canScrollForward else state.canScrollBackward,
            modifier.align(if (forward) Alignment.CenterEnd else Alignment.CenterStart).fillMaxHeight(),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            val fade = listOf(fadeColor.copy(alpha = 0f), fadeColor.copy(alpha = 0.85f), fadeColor)
            Box(
                Modifier
                    .fillMaxHeight()
                    .width(ScrollHintDefaults.FadeHeight)
                    .background(Brush.horizontalGradient(if (forward) fade else fade.reversed()))
                    .scrollable(state, Orientation.Horizontal, reverseDirection = true)
                    .hoverable(interaction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(interactionSource = interaction, indication = null) {
                        scope.launch { state.animateScrollBy(if (forward) stepPx else -stepPx) }
                    },
                contentAlignment = if (forward) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Icon(
                    if (forward) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    contentDescription = if (forward) "Scroll right" else "Scroll left",
                    tint = if (hovered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 2.dp).size(24.dp),
                )
            }
        }
    }
}

/** The wheel turned over a horizontal scrollable [state] scrolls it along, each notch as far as a vertical list's. */
fun Modifier.wheelScrollsAlong(state: ScrollableState): Modifier = pointerInput(state) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            if (event.type != PointerEventType.Scroll) continue
            val change = event.changes.first()
            val delta = change.scrollDelta
            // A vertical turn moves along; a sideways one, from a trackpad or a tilted wheel, as it is.
            val along = if (kotlin.math.abs(delta.y) > kotlin.math.abs(delta.x)) delta.y else delta.x
            if (along != 0f && state.dispatchRawDelta(along * WHEEL_STEP) != 0f) change.consume()
        }
    }
}

// How far one notch of the wheel moves a row along, in pixels.
private const val WHEEL_STEP = 48f
