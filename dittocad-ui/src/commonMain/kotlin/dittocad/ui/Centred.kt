package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt

/** Places [content] with its middle at [at]. */
@Composable
internal fun Centred(at: Offset, keepInside: Boolean = false, content: @Composable () -> Unit) {
    Layout(content) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            fun origin(centre: Float, extent: Int, limit: Int): Int {
                val start = (centre - extent / 2f).roundToInt()
                return if (keepInside) start.coerceAtMost(limit - extent).coerceAtLeast(0) else start
            }
            placeables.forEach {
                it.place(IntOffset(origin(at.x, it.width, constraints.maxWidth), origin(at.y, it.height, constraints.maxHeight)))
            }
        }
    }
}
