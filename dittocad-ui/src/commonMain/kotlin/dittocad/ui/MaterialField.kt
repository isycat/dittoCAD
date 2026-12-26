package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.isycat.compose.components.outerShadow
import dittocad.exchange.step.Colour
import dittocad.model.document.Material
import kotlin.math.abs
import kotlin.math.roundToInt

/** Marks the popup a material is chosen in. */
const val MATERIAL_POPUP = "material-popup"

/** Marks the popup's value boxes: this, a colon and the row's label. */
const val MATERIAL_VALUE = "material-popup:value"

/**
 * A material to choose, labelled [label]: a swatch of its base colour, its code written on it, that opens a popup
 * beside it where the base colour, how metallic and how rough it is, the colour it glows in and its opacity are set,
 * the model showing each as it is set (the owner, 2026-11-16). [chosen] is the user's own choice, null where they have
 * made none; then the swatch shows [shown], what the surface is otherwise, and says where that comes from, [given]. A
 * choice can be taken back, which shows the given one again. A drag in the popup is one edit, [begin] to [end]. Where
 * [opening], as a command asks, the popup opens at once, and [opened] says it did.
 */
@Composable
fun MaterialRow(
    label: String,
    chosen: Material?,
    shown: Material,
    given: String,
    begin: () -> Unit,
    end: () -> Unit,
    opening: Boolean = false,
    opened: () -> Unit = {},
    onChange: (Material?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(opening) {
        if (opening) {
            open = true
            opened()
        }
    }
    val material = chosen ?: shown
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        FieldLabel(label)
        Swatch(material, if (chosen == null) given else null, open, Modifier.weight(1f)) { open = !open }
        if (chosen != null) PanelButton(Icons.Outlined.Close, Language.spoken.backTo(given)) { onChange(null) }
        // Beside the row, never in it: nothing in the panel moves as it opens (UX standards, 11.9).
        if (open) MaterialPopup(material, begin, end, { open = false }) { onChange(it) }
    }
}

/** The material as a swatch of its base colour with its code on it, its glow a dot, and [note] where it is given, not chosen. */
@Composable
private fun Swatch(material: Material, note: String?, open: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val fill = material.base.color()
    val ink = inkOn(fill)
    val border = if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier.height(SWATCH_HEIGHT).clip(MaterialTheme.shapes.small).background(fill)
            .border(1.dp, border, MaterialTheme.shapes.small)
            .pointerTarget().clickable(onClick = onToggle)
            .semantics { contentDescription = Language.spoken.pickerMaterialHex(material.base.hex) }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(material.base.hex.uppercase(), style = MaterialTheme.typography.bodySmall, color = ink, modifier = Modifier.weight(1f))
        if (material.glows) Box(Modifier.size(GLOW_DOT).background(material.emissive.color(), CircleShape).border(1.dp, ink, CircleShape))
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = ink) }
    }
}

/** Dark writing on light colours and light on dark, so it reads on any [fill]. */
private fun inkOn(fill: Color): Color =
    if (LUMA_RED * fill.red + LUMA_GREEN * fill.green + LUMA_BLUE * fill.blue > LIGHT) Color(DARK_INK) else Color(LIGHT_INK)

/** Which of a material's two colours the popup's picker sets. */
private enum class Tint(private val titleSaid: () -> String) {
    BASE({ Language.spoken.base() }),
    EMISSIVE({ Language.spoken.emissive() }),
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()
}

/**
 * The popup [material] is set in, beside what opened it: its base and emissive colours, one of them in the picker, and
 * a level each for how metallic, how rough and how opaque it is. Escape, or a click anywhere else, closes it.
 */
@Composable
private fun MaterialPopup(material: Material, begin: () -> Unit, end: () -> Unit, close: () -> Unit, onChange: (Material) -> Unit) {
    val gap = with(LocalDensity.current) { POPUP_GAP.roundToPx() }
    Popup(remember(gap) { Beside(gap) }, onDismissRequest = close, properties = PopupProperties(focusable = true)) {
        ClosesOnEscape(close)
        // The popup has the keyboard from the moment it opens, so Escape reaches it wherever in it the keyboard is.
        val keyboard = remember { FocusRequester() }
        LaunchedEffect(Unit) { keyboard.requestFocus() }
        val escapes = Modifier.dialogKeys(LocalKeys.current, cancel = close)
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.width(POPUP_WIDTH).border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
                .testTag(MATERIAL_POPUP).then(escapes).focusRequester(keyboard).focusable()
                .outerShadow(8.dp, MaterialTheme.shapes.medium),
        ) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                var tint by remember { mutableStateOf(Tint.BASE) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tint.entries.forEach { which ->
                        val colour = if (which == Tint.BASE) material.base else material.emissive
                        TintTab(which, colour, tint == which, Modifier.weight(1f)) { tint = which }
                    }
                }
                // Each colour keeps its own hue in the picker.
                key(tint) {
                    ColourPicker(if (tint == Tint.BASE) material.base else material.emissive, begin, end) { picked ->
                        onChange(if (tint == Tint.BASE) material.copy(base = picked) else material.copy(emissive = picked))
                    }
                }
                LevelRow(Language.spoken.metallic(), material.metallic, begin, end) { onChange(material.copy(metallic = it)) }
                LevelRow(Language.spoken.roughness(), material.roughness, begin, end) { onChange(material.copy(roughness = it)) }
                LevelRow(Language.spoken.opacity(), material.opacity, begin, end) { onChange(material.copy(opacity = it)) }
                // How strongly it glows: its emissive colour up to ten times over, past which any colour is white.
                LevelRow(GLOW, material.emissiveIntensity, begin, end, Material.MOST_GLOW) {
                    onChange(material.copy(emissiveIntensity = it))
                }
                // The materials saved, to pick one or to save this one by a name.
                LocalMaterials.current?.let { library -> MaterialLibrarySection(library, material, onChange) }
            }
        }
    }
}

/** Beside what opened it, on its left where there is room and else on its right, and within the window. */
private class Beside(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val left = anchorBounds.left - gap - popupContentSize.width
        val right = (anchorBounds.right + gap).coerceAtMost(windowSize.width - popupContentSize.width)
        val top = anchorBounds.top.coerceAtMost(windowSize.height - popupContentSize.height)
        return IntOffset(if (left >= 0) left else right.coerceAtLeast(0), top.coerceAtLeast(0))
    }
}

/** One of the material's colours, to set in the picker: its name over a swatch of it, outlined while it is the one set. */
@Composable
private fun TintTab(tint: Tint, colour: Colour, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val fill = colour.color()
    val border = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier.height(SWATCH_HEIGHT).clip(MaterialTheme.shapes.small).background(fill)
            .border(if (chosen) 2.dp else 1.dp, border, MaterialTheme.shapes.small)
            .pointerTarget().clickable(onClick = onClick)
            .semantics {
                contentDescription = "${tint.title} colour"
                stateDescription = colour.hex
            }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(tint.title, style = MaterialTheme.typography.bodySmall, color = inkOn(fill))
    }
}

/**
 * A level from none to all, labelled [label]: a bar filled as far as [value], from 0 to 1, set by a press or a drag
 * along it, one edit from [begin] to [end], or typed as a percentage after it.
 */
@Composable
private fun LevelRow(label: String, value: Double, begin: () -> Unit, end: () -> Unit, most: Double = 1.0, onChange: (Double) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LEVEL_LABEL))
        Level(label, value, Modifier.weight(1f), begin, end, most, onChange)
    }

/**
 * A level from none to [most], named [label]: a bar filled as far as [value], set by a press or a drag along it, one
 * edit from [begin] to [end], or typed as a percentage after it, in the box every value is typed in.
 */
@Composable
internal fun Level(
    label: String,
    value: Double,
    modifier: Modifier,
    begin: () -> Unit = {},
    end: () -> Unit = {},
    most: Double = 1.0,
    onChange: (Double) -> Unit,
) {
    val level = value.coerceIn(0.0, most)
    val percent = (level * PERCENT).roundToInt()
    val read = { typed: String -> percentOf(typed, most * PERCENT) }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        var bar by remember { mutableStateOf(1) }
        Box(
            Modifier.weight(1f).height(14.dp).clip(MaterialTheme.shapes.small).background(FieldFill).onSizeChanged { bar = it.width }
                .semantics {
                    contentDescription = label
                    stateDescription = "$percent%"
                }
                .pressAndDrag(begin, end, sideways = true) {
                    onChange(((it.x / bar).coerceIn(0f, 1f) * most * PERCENT).roundToInt() / PERCENT)
                },
        ) {
            Box(Modifier.fillMaxHeight().fillMaxWidth((level / most).toFloat()).background(MaterialTheme.colorScheme.primary))
        }
        TypedValue("$percent%", read, Modifier.width(LEVEL_FIELD).testTag("$MATERIAL_VALUE:$label")) { typed ->
            read(typed)?.let { onChange(it.removeSuffix("%").toDouble() / PERCENT) }
        }
    }
}

/**
 * A value of the popup typed in the box every value is typed in ([ValueBox]): focused, its value is selected and its
 * unit left out, what is typed is taken as typing pauses where [read] reads it, Enter takes it and Escape puts it back.
 * [read] gives what is typed as [shown] would write it, or null where it is no value yet.
 */
@Composable
private fun TypedValue(shown: String, read: (String) -> String?, modifier: Modifier, take: (String) -> Unit) {
    val edit = rememberValueEdit(shown, shown, { typed -> read(typed)?.let { FieldCheck.Valid(null, it) } ?: FieldCheck.Invalid("") }, take)
    ValueBox(edit, modifier)
}

/** [typed] as a level written as a whole percentage from 0 to [most], its percent sign optional; null where it is none. */
internal fun percentOf(typed: String, most: Double = PERCENT): String? =
    typed.trim().removeSuffix("%").trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.let { "${it.coerceIn(0.0, most).roundToInt()}%" }

/** [typed] as a colour's code, its hash optional; null where it is none. */
internal fun hexOf(typed: String): String? = typed.trim().let { if (it.startsWith("#")) it else "#$it" }.let(Colour::of)?.hex

/** Picks a colour in sRGB by saturation and value in a square, hue along a bar, or its hex code. */
@Composable
private fun ColourPicker(colour: Colour, begin: () -> Unit, end: () -> Unit, onChange: (Colour) -> Unit) {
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
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var square by remember { mutableStateOf(IntSize(1, 1)) }
        Box(
            Modifier.fillMaxWidth().height(SQUARE_HEIGHT).clip(MaterialTheme.shapes.small).onSizeChanged { square = it }
                .background(Brush.horizontalGradient(listOf(Color.White, hueColor(hsv.hue))))
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                .semantics { contentDescription = Language.spoken.saturationAndValue() }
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
                .semantics { contentDescription = Language.spoken.hue() }
                .pressAndDrag(begin, end) { emit(hsv.copy(hue = (it.x / bar).coerceIn(0f, 1f))) },
        ) {
            Box(Modifier.offset { IntOffset((hsv.hue * bar).roundToInt() - 3, 0) }.width(6.dp).fillMaxHeight().border(2.dp, Color.White))
        }
        ValueRow({ RowLabel(Language.spoken.hex(), it) }) { place ->
            TypedValue(colour.hex, ::hexOf, place.testTag("$MATERIAL_VALUE:Hex")) { typed ->
                Colour.of(typed)?.let { picked -> emit(hsvOf(picked)) }
            }
        }
    }
}

/**
 * Picks at the pointer from the moment it goes down until it comes up, a click as much as a drag, the whole press one
 * edit. What it calls is what was given last, so a pick made after another reads what that one left. Where only going
 * [sideways] picks, a finger picks once it has gone that way or is let go where it was: going up or down it scrolls.
 */
@Composable
private fun Modifier.pressAndDrag(begin: () -> Unit, end: () -> Unit, sideways: Boolean = false, pick: (Offset) -> Unit): Modifier {
    val begins by rememberUpdatedState(begin)
    val ends by rememberUpdatedState(end)
    val picks by rememberUpdatedState(pick)
    val press = remember { PickPress() }
    return pointerSteps(Unit) { step ->
        val starts = {
            step.consume()
            claim()
            press.picking = true
            begins()
            picks(step.position)
        }
        when (step.kind) {
            StepKind.PRESS -> if (!step.consumed) {
                press.from = step.position
                press.waiting = sideways && step.type == PointerType.Touch
                if (!press.waiting) starts()
            }
            StepKind.DRAGGED -> if (press.waiting) {
                press.waiting = false
                if (!step.consumed && step.slides(press.from)) starts()
            }
            StepKind.MOVE -> if (press.picking) picks(step.position)
            StepKind.RELEASE -> {
                if (press.waiting && !step.consumed) starts()
                if (press.picking) ends()
                press.picking = false
                press.waiting = false
            }
            else -> Unit
        }
    }
}

/** A press on a bar or square values are picked on: where it went down, whether it picks, and whether it is still [waiting] to. */
private class PickPress(var from: Offset = Offset.Zero, var picking: Boolean = false, var waiting: Boolean = false)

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
private const val PERCENT = 100.0

/** The popup's row of how strongly the material glows. */
internal val GLOW: String get() = Language.spoken.glow()
private val SWATCH_HEIGHT = 28.dp
private val SQUARE_HEIGHT = 120.dp
private val GLOW_DOT = 12.dp
private val POPUP_WIDTH = 264.dp

// How far the popup stands from what opened it: clear of the panel that holds it.
private val POPUP_GAP = 22.dp
private val LEVEL_LABEL = 72.dp
private val LEVEL_FIELD = 58.dp
