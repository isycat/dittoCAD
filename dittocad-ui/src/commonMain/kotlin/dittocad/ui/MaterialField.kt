package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.isycat.compose.ditto.Choice
import com.isycat.compose.ditto.ColourPicker
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Limits
import com.isycat.compose.ditto.Measure
import com.isycat.compose.ditto.Popover
import com.isycat.compose.ditto.PropertyRow
import com.isycat.compose.ditto.PropertyRows
import com.isycat.compose.ditto.ReferenceField
import com.isycat.compose.ditto.ViewSwitch
import dittocad.exchange.step.Colour
import dittocad.model.document.Material
import kotlin.math.roundToInt
import com.isycat.compose.ditto.NumberField as SharedNumberField

/** Marks the popup a material is chosen in. */
const val MATERIAL_POPUP = "material-popup"

/** Marks the popup's value boxes: this, a colon and the row's label. */
const val MATERIAL_VALUE = "material-popup:value"

/**
 * A material to choose, labelled [label]: a dot of its base colour and what it is called, by the name it is saved under
 * or its code, that opens a popup beside it where the base colour, how metallic and how rough it is, the colour it glows in and its opacity are set,
 * the model showing each as it is set (the owner, 2026-11-16). [chosen] is the user's own choice, null where they have
 * made none; then the dot shows [shown], what the surface is otherwise, and its words where that comes from, [given]. A
 * choice can be taken back, which shows the given one again. All that is set while the popup is open is one edit, [begin] to [end]. Where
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
    val saved = LocalMaterials.current?.saved.orEmpty()
    val called = if (chosen ==
        null
    ) {
        given.replaceFirstChar(Char::uppercase)
    } else {
        saved.firstOrNull { it.material == chosen }?.name ?: chosen.base.hex.uppercase()
    }
    Box {
        PropertyRow(label) {
            ReferenceField(
                called,
                { open = !open },
                label,
                { Box(contentAlignment = Alignment.Center) { Swatch(material) } },
                Modifier.weight(1f).testTag("$MATERIAL_FIELD:$label"),
                open = open,
                onClear = if (chosen == null) null else ({ onChange(null) }),
            )
        }
        // Beside the panel, never in it: nothing in the panel moves as it opens (UX standards, 11.9).
        if (open) MaterialPopup(material, begin, end, { open = false }) { onChange(it) }
    }
}

/** Marks the field a material is chosen in, by its label. */
const val MATERIAL_FIELD = "material-field"

/** A dot of the material's base colour, its glow a smaller one in it. */
@Composable
private fun Swatch(material: Material) = Box(
    Modifier.size(SWATCH_DOT).background(material.base.color(), CircleShape).border(1.dp, Ditto.colors.outlineVariant, CircleShape)
        .semantics { contentDescription = Language.spoken.pickerMaterialHex(material.base.hex) },
    Alignment.Center,
) { if (material.glows) Box(Modifier.size(GLOW_DOT).background(material.emissive.color(), CircleShape)) }

/** Which of a material's two colours the popup's picker sets. */
private enum class Tint(private val titleSaid: () -> String) {
    BASE({ Language.spoken.base() }),
    EMISSIVE({ Language.spoken.emissive() }),
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()
}

/**
 * The popup [material] is set in, beside what opened it: its base and emissive colours, one of them in the picker,
 * a level each for how metallic, how rough and how opaque it is, and the library. Escape, or a click anywhere else, closes it.
 */
@Composable
private fun MaterialPopup(material: Material, begin: () -> Unit, end: () -> Unit, close: () -> Unit, onChange: (Material) -> Unit) {
    val gap = with(LocalDensity.current) { POPUP_GAP.roundToPx() }
    val ends by rememberUpdatedState(end)
    val whole = remember { PopupEdit() }
    DisposableEffect(whole) { onDispose { if (whole.begun) ends() } }
    val set = { to: Material ->
        if (!whole.begun) begin()
        whole.begun = true
        onChange(to)
    }
    Popup(remember(gap) { Beside(gap) }, onDismissRequest = close, properties = PopupProperties(focusable = true)) {
        ClosesOnEscape(close)
        // The popup has the keyboard from the moment it opens, so Escape reaches it wherever in it the keyboard is.
        val keyboard = remember { FocusRequester() }
        LaunchedEffect(Unit) { keyboard.requestFocus() }
        val escapes = Modifier.dialogKeys(LocalKeys.current, cancel = close)
        Popover(Modifier.width(POPUP_WIDTH).testTag(MATERIAL_POPUP).then(escapes).focusRequester(keyboard).focusable()) {
            var tint by remember { mutableStateOf(Tint.BASE) }
            ViewSwitch(Tint.entries.map { Choice(it, it.title) }, tint, { tint = it })
            // Each colour keeps its own hue in the picker.
            key(tint) {
                ColourPicker(
                    (if (tint == Tint.BASE) material.base else material.emissive).color(),
                    { picked ->
                        set(
                            if (tint ==
                                Tint.BASE
                            ) {
                                material.copy(base = picked.colour())
                            } else {
                                material.copy(emissive = picked.colour())
                            },
                        )
                    },
                    Modifier.fillMaxWidth().typingField { it.hasFocus },
                )
            }
            PropertyRows {
                LevelRow(Language.spoken.metallic(), material.metallic) { set(material.copy(metallic = it)) }
                LevelRow(Language.spoken.roughness(), material.roughness) { set(material.copy(roughness = it)) }
                LevelRow(Language.spoken.opacity(), material.opacity) { set(material.copy(opacity = it)) }
                // How strongly it glows: its emissive colour up to ten times over, past which any colour is white.
                LevelRow(GLOW, material.emissiveIntensity, Material.MOST_GLOW) { set(material.copy(emissiveIntensity = it)) }
            }
            // The materials saved, to pick one or to save this one by a name.
            LocalMaterials.current?.let { library -> MaterialLibrarySection(library, material, set) }
        }
    }
}

/** What is set while the popup is open, one edit however much that is: whether it has [begun]. */
private class PopupEdit(var begun: Boolean = false)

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

/** A level from none to all, labelled [label], in the popup: see [Level]. */
@Composable
private fun LevelRow(label: String, value: Double, most: Double = 1.0, onChange: (Double) -> Unit) =
    PropertyRow(label) { Level(label, value, Modifier.weight(1f), most = most, onChange = onChange) }

/**
 * A level from none to [most], named [label], in whole percent: the shared number field filled as far as [value], dragged
 * along or typed in, each shown live and kept as one edit from [begin] to [end], or put back.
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
    val edit = remember { LevelEdit() }
    val now by rememberUpdatedState(value)
    fun take(percent: Double) = onChange(percent.coerceIn(0.0, most * PERCENT).roundToInt() / PERCENT)
    fun ends() {
        if (edit.from != null) end()
        edit.from = null
    }
    SharedNumberField(
        (value.coerceIn(0.0, most) * PERCENT).roundToInt().toDouble(),
        {
            take(it)
            ends()
        },
        label,
        modifier.leavesForHistory().typingField { it.hasFocus }.testTag("$MATERIAL_VALUE:$label"),
        unit = Measure.Percent,
        onLive = {
            if (edit.from == null) {
                edit.from = now
                begin()
            }
            take(it)
        },
        limits = Limits(0.0, most * PERCENT),
        decimals = 0,
        onBack = {
            edit.from?.let(onChange)
            ends()
        },
        onEnter = entersAsValues(),
    )
}

/** A level being dragged or typed: what it was [from] as the edit began, null while there is none. */
private class LevelEdit(var from: Double? = null)

/** What is picked in the shared picker, as a material's colour. */
internal fun Color.colour(): Colour = toArgb().let { Colour(it shr RED and BYTE, it shr GREEN and BYTE, it and BYTE) }

internal fun Colour.color(): Color = Color(red, green, blue)

private const val BYTE = 255
private const val RED = 16
private const val GREEN = 8
private const val PERCENT = 100.0

/** The popup's row of how strongly the material glows. */
internal val GLOW: String get() = Language.spoken.glow()
private val SWATCH_DOT = 12.dp
private val GLOW_DOT = 6.dp
private val POPUP_WIDTH = 260.dp

// How far the popup stands from what opened it: clear of the panel that holds it.
private val POPUP_GAP = 22.dp
