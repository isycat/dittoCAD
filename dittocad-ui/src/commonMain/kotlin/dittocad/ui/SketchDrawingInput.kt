package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.outerShadow
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Field
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.evaluation.evaluateExpression
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

@Composable
internal fun DrawingSizeField(session: Session) {
    val mode = session.view.sketch
    val input = mode.sizeInput ?: return
    val home = LocalHome.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val shape = MaterialTheme.shapes.small
    Field(
        input.current,
        { typed ->
            if (typed != input.current) session.editSize(typed)
            if (mode.sizeInput == null) home?.requestFocus()
        },
        Language.spoken.size(),
        Modifier.width(SIZE_EDITOR_WIDTH).outerShadow(FIELD_SHADOW, shape).testTag(SIZE_EDITOR).focusRequester(focus)
            .typingField { it.hasFocus }.onPreviewKeyEvent { event ->
                val command = event.key == Key.Tab || event.key == Key.Enter || event.key == Key.NumPadEnter ||
                    event.key == Key.Escape || (event.key == Key.Backspace && input.current.isEmpty())
                val taken = command && event.type == KeyEventType.KeyDown && typedSize(session, event)
                if (taken && mode.sizeInput == null) home?.requestFocus()
                taken
            },
        error = Language.spoken.sizeCantBeUsed().takeIf { input.invalid },
        live = true,
        selection = { TextRange(it.length) },
    )
}

// The shadow of the field on the model, which has no ground under it but its own.
private val FIELD_SHADOW = 6.dp

internal data class DrawingValue(val written: String, val value: Double)

/** Sizes typed one after another, commas between them, the one [active] in the field open on the model. */
internal abstract class SizeInput(val text: String, val active: Int) {
    protected val parts = text.split(',')
    val current = parts.getOrNull(active).orEmpty()

    /** Whether nothing is typed in any of its fields: a click then places what the pointer gives, as with none open. */
    val blank = parts.all { it.isBlank() }
    abstract val fieldCount: Int
    abstract val invalid: Boolean
    abstract val ready: Boolean

    fun replaced(value: String): String = (0..maxOf(active, parts.lastIndex))
        .joinToString(",") { if (it == active) value else parts.getOrNull(it).orEmpty() }
        .trimEnd(',')
}

internal class DrawingInput(val tool: SketchTool, text: String, active: Int, parameters: Map<String, Quantity>) : SizeInput(text, active) {
    private val rectangle = tool == SketchTool.RECTANGLE || tool == SketchTool.CENTRE_RECTANGLE
    private val polygon = tool == SketchTool.POLYGON
    val first = read(parts.first(), Dimension.LENGTH, parameters)
    val height = if (rectangle) read(parts.getOrNull(1), Dimension.LENGTH, parameters) else null
    val sides = if (polygon) parts.getOrNull(1)?.trim()?.toIntOrNull()?.takeIf { it in LEAST_SIDES..MOST_SIDES } else null
    val angle = when (tool) {
        SketchTool.LINE -> read(parts.getOrNull(1), Dimension.ANGLE, parameters)
        SketchTool.POLYGON -> read(parts.getOrNull(2), Dimension.ANGLE, parameters)
        else -> null
    }
    override val fieldCount = when {
        polygon -> 3
        rectangle || tool == SketchTool.LINE -> 2
        else -> 1
    }
    val dimensionIndex = if (polygon) 0 else active
    override val invalid = parts.indices.any { index ->
        parts[index].isNotBlank() && when (index) {
            0 -> first == null
            1 -> height == null && sides == null && (polygon || angle == null)
            2 -> !polygon || angle == null
            else -> true
        }
    }
    override val ready = !invalid && (first != null || height != null || (tool == SketchTool.LINE && angle != null))

    private fun read(text: String?, dimension: Dimension, parameters: Map<String, Quantity>): DrawingValue? {
        if (text.isNullOrBlank()) return null
        val written = definitionOf(text, dimension, parameters)
        return evaluateExpression(written, parameters).valueOrNull()
            ?.takeIf { it.dimension == dimension && it.value.isFinite() && (dimension != Dimension.LENGTH || it.value > 0.0) }
            ?.let { DrawingValue(written, it.value) }
    }
}

internal val SketchMode.drawingSize: Boolean
    get() = when {
        threeD -> tool == SketchTool.LINE && chainedFrom != null
        placed.size == 2 -> tool == SketchTool.SLOT || tool == SketchTool.ARC_3_POINTS || tool == SketchTool.CIRCLE_3_POINTS
        else -> tool.types && placed.size == 1
    }

internal val SketchMode.previewSides: Int get() = drawingInput?.sides ?: sides

/** Where the tool's next point goes: at the pointer, moved to what is typed. */
internal fun SketchMode.previewPoint(): Vec2? {
    val input = drawingInput ?: return pointer
    val from = placed.firstOrNull()?.at ?: return pointer
    val aim = pointer ?: from
    val length = input.first?.value
    return when (tool) {
        SketchTool.ARC_3_POINTS, SketchTool.CIRCLE_3_POINTS -> length?.let { throughAtRadius(from, placed.last().at, aim, it) } ?: aim
        SketchTool.RECTANGLE, SketchTool.CENTRE_RECTANGLE -> cornerTyped(input, from, aim, half = tool == SketchTool.CENTRE_RECTANGLE)
        SketchTool.SLOT -> if (placed.size == 2) sideTyped(from, placed.last().at, aim, length) else alongTyped(input, from, aim)
        else -> alongTyped(input, from, aim)
    }
}

/** A rectangle's far corner from [from], each way as long as typed, or as far as [aim]; from its centre, [half] that. */
private fun cornerTyped(input: DrawingInput, from: Vec2, aim: Vec2, half: Boolean): Vec2 {
    fun extent(size: Double?, raw: Double): Double {
        val distance = size?.let { if (half) it / 2 else it } ?: return raw
        return if (raw < 0) -distance else distance
    }
    return from + Vec2(extent(input.first?.value, aim.x - from.x), extent(input.height?.value, aim.y - from.y))
}

/** [aim] moved square to a slot's middle line, from [from] to [to], to half the [width] typed from it. */
private fun sideTyped(from: Vec2, to: Vec2, aim: Vec2, width: Double?): Vec2 {
    val axis = to - from
    if (width == null || axis.length == 0.0) return aim
    val normal = Vec2(-axis.y, axis.x) * (1.0 / axis.length)
    val offset = (aim - from) dot normal
    return aim + normal * ((if (offset < 0) -width else width) / 2 - offset)
}

/** From [from] the way typed, or [aim] is, as far as typed, or [aim] is. */
private fun alongTyped(input: DrawingInput, from: Vec2, aim: Vec2): Vec2 {
    val delta = aim - from
    val way = input.angle?.value?.let { Vec2(cos(it), sin(it)) }
        ?: if (delta.length == 0.0) Vec2(1.0, 0.0) else delta * (1.0 / delta.length)
    return from + way * (input.first?.value ?: delta.length)
}

private fun throughAtRadius(a: Vec2, b: Vec2, aim: Vec2, radius: Double): Vec2? {
    val chord = b - a
    val half = chord.length / 2
    if (half == 0.0 || radius < half) return null
    val middle = (a + b) * 0.5
    val normal = Vec2(-chord.y, chord.x) * (1.0 / chord.length)
    val side = if (((aim - middle) dot normal) < 0.0) -1.0 else 1.0
    val offset = sqrt((radius - half) * (radius + half))
    val rise = if (aim.distanceTo(middle) > half) radius + offset else half * half / (radius + offset)
    return middle + normal * (side * rise)
}

/** This aim [length] from [start], the way it is from there; null where it is at [start]. */
internal fun SpaceAim.atLength(start: Vec3?, length: Double): SpaceAim? {
    val way = start?.let { at - it }?.takeIf { it.length > 0.0 }?.normalized() ?: return null
    return SpaceAim(start + way * length, (on as? SpaceSnap.Along) ?: SpaceSnap.Free)
}
