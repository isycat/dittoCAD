package dittocad.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.ScrollHintDefaults
import com.isycat.compose.components.middleClickAutoScroll
import kotlinx.coroutines.launch
import kotlin.math.abs

/** The room a panel keeps under the last of what it holds, inside what scrolls. */
val PANEL_FOOT = 8.dp

/** How much of the content still shows halfway down a faded end, as compose-lib's faded edges leave it. */
private const val HALFWAY_SHOWN = 0.15f

/**
 * A column that scrolls, sized by its content up to the room it has, with an arrow wherever there is more to see, as
 * compose-lib's faded edges have them (cardSTUDIO's lists); the middle button scrolls it too. Towards an end with more
 * past it the content itself fades away, to nothing at the very edge, so it runs out of view whatever is behind it: a
 * panel the model shows through has no colour of its own to fade into, and one painted over it stood out as a band (the
 * owner, 2026-11-16). [after] is the room kept after the last of the content, inside what scrolls, so the column itself
 * reaches the edge of what holds it. [arrowsAtStart] puts the arrows at the start of the ends, in the gutter, for a
 * column whose controls stand in its middle or at its end, so no arrow ever sits over one of them.
 */
@Composable
fun HintedColumn(
    modifier: Modifier = Modifier,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    after: Dp = 0.dp,
    arrowsAtStart: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val state = rememberScrollState()
    Box {
        Column(
            Modifier.fadedEnds(
                state,
            ).then(modifier).scrollsWhileDragging(state).verticalScroll(state).middleClickAutoScroll(state).padding(bottom = after),
            horizontalAlignment = horizontalAlignment,
            content = content,
        )
        ScrollArrow(state, down = false, arrowsAtStart) { state.viewportSize }
        ScrollArrow(state, down = true, arrowsAtStart) { state.viewportSize }
    }
}

/**
 * [HintedColumn] for a list that may be long: only the rows in view are composed, laid out and drawn, so what it costs
 * goes by the room it has, not by how much it lists.
 */
@Composable
fun HintedLazyColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    after: Dp = 0.dp,
    content: LazyListScope.() -> Unit,
) {
    Box {
        LazyColumn(
            Modifier.fadedEnds(state).then(modifier).scrollsWhileDragging(state).middleClickAutoScroll(state),
            state,
            contentPadding = PaddingValues(bottom = after),
            content = content,
        )
        ScrollArrow(state, down = false) { state.layoutInfo.viewportSize.height }
        ScrollArrow(state, down = true) { state.layoutInfo.viewportSize.height }
    }
}

/**
 * Fades what it draws away towards each end [state] can still scroll past, along [orientation], over the reach of
 * compose-lib's faded edges: its own pixels made see-through, nothing painted over them, so it runs out of view
 * whatever is behind it. Drawn apart from what is behind only while an end is faded.
 */
@Composable
internal fun Modifier.fadedEnds(state: ScrollableState, orientation: Orientation = Orientation.Vertical): Modifier {
    val start = animateFloatAsState(if (state.canScrollBackward) 1f else 0f)
    val end = animateFloatAsState(if (state.canScrollForward) 1f else 0f)
    return graphicsLayer {
        compositingStrategy = if (start.value > 0f || end.value > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithContent {
        drawContent()
        val vertical = orientation == Orientation.Vertical
        val length = if (vertical) size.height else size.width
        val reach = minOf(ScrollHintDefaults.FadeHeight.toPx(), length / 2)
        if (start.value > 0f) fade(vertical, kept(start.value), reach, 0f)
        if (end.value > 0f) fade(vertical, kept(end.value), length - reach, length)
    }
}

/** Keeps of what is drawn as much as [kept] says, from where it is [whole] to the [edge] it fades away at. */
private fun DrawScope.fade(vertical: Boolean, kept: List<Color>, whole: Float, edge: Float) {
    val low = minOf(whole, edge)
    val reach = abs(edge - whole)
    if (vertical) {
        drawRect(Brush.verticalGradient(kept, whole, edge), Offset(0f, low), Size(size.width, reach), blendMode = BlendMode.DstIn)
    } else {
        drawRect(Brush.horizontalGradient(kept, whole, edge), Offset(low, 0f), Size(reach, size.height), blendMode = BlendMode.DstIn)
    }
}

/** How much of the content is kept from where an end's fade starts to the edge, the fade [strength] of the way in. */
private fun kept(strength: Float) =
    listOf(Color.Black, Color.Black.copy(alpha = 1f - (1f - HALFWAY_SHOWN) * strength), Color.Black.copy(alpha = 1f - strength))

/**
 * The arrow at an end of what [state] scrolls, shown while there is more past that end: a click scrolls a step that way,
 * never past what was hidden of the [viewport] it shows through, and the wheel works over it. Nothing is painted behind
 * it: the content fades by itself.
 */
@Composable
private fun BoxScope.ScrollArrow(state: ScrollableState, down: Boolean, atStart: Boolean = false, viewport: () -> Int) {
    val scope = rememberCoroutineScope()
    val more = if (down) state.canScrollForward else state.canScrollBackward
    val fade = with(LocalDensity.current) { ScrollHintDefaults.FadeHeight.toPx() }
    val most = with(LocalDensity.current) { ScrollHintDefaults.Step.toPx() }
    AnimatedVisibility(
        more,
        Modifier.align(if (down) Alignment.BottomCenter else Alignment.TopCenter).fillMaxWidth(),
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        val interaction = remember { MutableInteractionSource() }
        val hovered by interaction.collectIsHoveredAsState()
        // The band takes no pointer at all: what shows faded under it is clicked, and scrolled by the wheel, as the
        // rest of the column is. Only the arrow takes a click, to scroll a step.
        Box(
            Modifier.fillMaxWidth().height(ScrollHintDefaults.FadeHeight),
            contentAlignment = when {
                atStart -> if (down) Alignment.BottomStart else Alignment.TopStart
                else -> if (down) Alignment.BottomCenter else Alignment.TopCenter
            },
        ) {
            Icon(
                if (down) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                contentDescription = if (down) Language.spoken.scrollDown() else Language.spoken.scrollUp(),
                tint = if (hovered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .scrollable(state, Orientation.Vertical, reverseDirection = true)
                    .hoverable(interaction).pointerHoverIcon(PointerIcon.Hand)
                    .clickable(interactionSource = interaction, indication = null) {
                        // Never by more than what shows between the two faded ends, so nothing slides past unseen.
                        val step = (viewport() - 2 * fade).takeIf { it > 0f }?.coerceAtMost(most) ?: most
                        scope.launch { state.animateScrollBy(if (down) step else -step) }
                    }
                    .padding(vertical = 2.dp).size(24.dp),
            )
        }
    }
}
