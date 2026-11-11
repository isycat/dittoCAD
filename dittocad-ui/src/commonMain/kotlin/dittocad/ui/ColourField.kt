package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dittocad.exchange.step.Colour
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A colour to choose, labelled [label]: a swatch of the colour shown, its code written on it, that opens a picker of
 * hue, saturation and value and a hex code under it. [chosen] is the user's own choice, null where they have made none;
 * then the swatch shows [shown], the colour given otherwise, and says where it comes from, [given]. A choice can be
 * taken back, which shows the given colour again. A drag across the picker is one edit, [begin] to [end].
 */
@Composable
fun ColourRow(
    label: String,
    chosen: Colour?,
    shown: Colour,
    given: String,
    begin: () -> Unit,
    end: () -> Unit,
    onChange: (Colour?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val colour = chosen ?: shown
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LABEL_WIDTH))
            Swatch(colour, if (chosen == null) given else null, open, Modifier.weight(1f)) { open = !open }
            if (chosen != null) PanelButton(Icons.Outlined.Close, "Back to $given") { onChange(null) }
        }
        if (open) ColourPicker(colour, begin, end, Modifier.padding(top = 6.dp)) { onChange(it) }
    }
}

/** The colour as a swatch with its code on it, and [note] after the code where it is given rather than chosen. */
@Composable
private fun Swatch(colour: Colour, note: String?, open: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val fill = colour.color()
    // Dark writing on light colours and light on dark, so the code reads on any swatch.
    val ink = if (LUMA_RED * fill.red + LUMA_GREEN * fill.green + LUMA_BLUE * fill.blue > LIGHT) Color(DARK_INK) else Color(LIGHT_INK)
    val border = if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier.height(SWATCH_HEIGHT).clip(MaterialTheme.shapes.small).background(fill)
            .border(1.dp, border, MaterialTheme.shapes.small)
            .pointerTarget().clickable(onClick = onToggle)
            .semantics { contentDescription = "Colour ${colour.hex}" }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(colour.hex.uppercase(), style = MaterialTheme.typography.bodySmall, color = ink, modifier = Modifier.weight(1f))
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = ink) }
    }
}

/** Picks a colour in sRGB by saturation and value in a square, hue along a bar, or its hex code. */
@Composable
private fun ColourPicker(colour: Colour, begin: () -> Unit, end: () -> Unit, modifier: Modifier, onChange: (Colour) -> Unit) {
    // The hue is kept apart from the colour: a grey or black has none of its own, and dragging through one keeps it.
    var kept by remember { mutableStateOf(hsvOf(colour)) }
    val hsv = if (colourOf(kept) == colour) {
        kept
    } else {
        hsvOf(colour).let { if (it.saturation == 0f || it.value == 0f) it.copy(hue = kept.hue) else it }
    }
    fun emit(next: Hsv) {
        kept = next
        onChange(colourOf(next))
    }
    Column(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        var square by remember { mutableStateOf(IntSize(1, 1)) }
        Box(
            Modifier.fillMaxWidth().height(SQUARE_HEIGHT).clip(MaterialTheme.shapes.small).onSizeChanged { square = it }
                .background(Brush.horizontalGradient(listOf(Color.White, hueColor(hsv.hue))))
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                .semantics { contentDescription = "Saturation and value" }
                .pressAndDrag(begin, end) {
                    emit(
                        hsv.copy(saturation = (it.x / square.width).coerceIn(0f, 1f), value = 1f - (it.y / square.height).coerceIn(0f, 1f)),
                    )
                },
        ) {
            val x = hsv.saturation * square.width
            val y = (1 - hsv.value) * square.height
            Box(
                Modifier.offset {
                    IntOffset((x - MARK_HALF).roundToInt(), (y - MARK_HALF).roundToInt())
                }.size(12.dp).border(2.dp, Color.White, CircleShape),
            )
        }
        var bar by remember { mutableStateOf(1) }
        Box(
            Modifier.fillMaxWidth().height(14.dp).clip(MaterialTheme.shapes.small)
                .background(Brush.horizontalGradient((0..HUE_STOPS).map { hueColor(it / HUE_STOPS.toFloat()) }))
                .onSizeChanged { bar = it.width }
                .semantics { contentDescription = "Hue" }
                .pressAndDrag(begin, end) { emit(hsv.copy(hue = (it.x / bar).coerceIn(0f, 1f))) },
        ) {
            Box(Modifier.offset { IntOffset((hsv.hue * bar).roundToInt() - 3, 0) }.width(6.dp).fillMaxHeight().border(2.dp, Color.White))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Hex", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LABEL_WIDTH))
            Field(colour.hex, { text -> Colour.of(text.trim())?.let { picked -> emit(hsvOf(picked)) } }, Modifier.weight(1f))
        }
    }
}

/** Picks at the pointer from the moment it goes down until it comes up, a click as much as a drag, the whole press one edit. */
private fun Modifier.pressAndDrag(begin: () -> Unit, end: () -> Unit, pick: (Offset) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        begin()
        try {
            pick(down.position)
            while (true) {
                val pointer = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!pointer.pressed) break
                pointer.consume()
                pick(pointer.position)
            }
        } finally {
            end()
        }
    }
}

/** A colour by its hue, saturation and value, each from 0 to 1. */
internal data class Hsv(val hue: Float, val saturation: Float, val value: Float)

internal fun hsvOf(colour: Colour): Hsv {
    val (r, g, b) = listOf(colour.red, colour.green, colour.blue).map { it / CHANNEL }
    val max = maxOf(r, g, b)
    val span = max - minOf(r, g, b)
    val hue = when {
        span == 0f -> 0f
        max == r -> ((g - b) / span).mod(SECTORS)
        max == g -> (b - r) / span + 2f
        else -> (r - g) / span + 4f
    } / SECTORS
    return Hsv(hue, if (max == 0f) 0f else span / max, max)
}

internal fun colourOf(hsv: Hsv): Colour {
    val sector = hsv.hue.coerceIn(0f, 1f) * SECTORS
    val chroma = hsv.value * hsv.saturation
    val second = chroma * (1 - abs(sector.mod(2f) - 1))
    // Round the hue: red to yellow, to green, to cyan, to blue, to magenta, and back to red.
    val sides = listOf(
        Triple(chroma, second, 0f),
        Triple(second, chroma, 0f),
        Triple(0f, chroma, second),
        Triple(0f, second, chroma),
        Triple(second, 0f, chroma),
        Triple(chroma, 0f, second),
    )
    val (r, g, b) = sides[sector.toInt().coerceIn(0, sides.lastIndex)]
    val lift = hsv.value - chroma
    return Colour(channel(r + lift), channel(g + lift), channel(b + lift))
}

private fun channel(fraction: Float) = (fraction.coerceIn(0f, 1f) * CHANNEL).roundToInt()

private fun hueColor(hue: Float): Color = colourOf(Hsv(hue, 1f, 1f)).color()

internal fun Colour.color(): Color = Color(red, green, blue)

private const val CHANNEL = 255f
private const val SECTORS = 6f
private const val HUE_STOPS = 6
private const val MARK_HALF = 6f
private const val LUMA_RED = 0.2126f
private const val LUMA_GREEN = 0.7152f
private const val LUMA_BLUE = 0.0722f
private const val LIGHT = 0.55f
private const val DARK_INK = 0xCC000000
private const val LIGHT_INK = 0xDDFFFFFF
private val SWATCH_HEIGHT = 28.dp
private val SQUARE_HEIGHT = 120.dp
