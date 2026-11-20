package dittocad.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * How a value is drawn in the [room] its box leaves it, in pixels: never cut away to nothing (owner, 2026-11-20: a
 * point's x and y showed empty). As it is where it fits; else smaller, down to [MIN_SCALE] of its size; and where even
 * that does not hold it, a plain number not being typed in is shown rounded to the decimals that fit, ending in "…",
 * the whole of it back as the box takes the keyboard. The box keeps its width whatever it holds.
 */
internal class ValueFit(val style: TextStyle, val shown: String?)

internal fun fitValue(text: String, style: TextStyle, room: Int, measurer: TextMeasurer, typing: Boolean): ValueFit {
    fun width(written: String, at: TextStyle) = measurer.measure(written, at, maxLines = 1, softWrap = false).size.width
    val full = width(text, style)
    if (room <= 0 || full <= room) return ValueFit(style, null)
    val smaller = style.copy(fontSize = style.fontSize * maxOf(MIN_SCALE, room.toFloat() / full))
    if (typing || width(text, smaller) <= room) return ValueFit(smaller, null)
    val shortened = shortenings(text).firstOrNull { width(it, smaller) <= room }
    return ValueFit(smaller, shortened)
}

/**
 * [text], a plain number with or without its unit, rounded to fewer and fewer decimals, then, for one too long even
 * whole, to fewer and fewer figures written with its power of ten; each marked as cut short.
 */
internal fun shortenings(text: String): Sequence<String> {
    val number = PLAIN_NUMBER.matchEntire(text.trim()) ?: return emptySequence()
    val (whole, unit) = number.groupValues[1] to number.groupValues[2]
    val decimals = whole.substringAfter('.', "").length
    val value = BigDecimal(whole)
    val rounded = (decimals - 1 downTo 0).asSequence().map { kept -> value.setScale(kept, RoundingMode.HALF_UP).toPlainString() }
    val long = value.abs() >= BigDecimal.TEN.pow(FIGURES)
    val figures = (FIGURES downTo 1).asSequence().takeWhile { long }.map { kept -> value.round(MathContext(kept)).toString() }
    return (rounded + figures).map { it + "…" + unit }
}

/** Draws [shown] in place of what the box holds: only while it is not being typed in, so no caret stands in it. */
internal class ShownShort(private val shown: String) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText = TransformedText(
        AnnotatedString(shown),
        object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset.coerceIn(0, shown.length)

            override fun transformedToOriginal(offset: Int) = offset.coerceIn(0, text.length)
        },
    )

    override fun equals(other: Any?) = other is ShownShort && other.shown == shown

    override fun hashCode() = shown.hashCode()
}

/** The least a value is drawn at, of its size, before it is rounded to fit instead. */
internal const val MIN_SCALE = 0.75f

/** The most figures a number too long even whole is first written with. */
private const val FIGURES = 4

private val PLAIN_NUMBER = Regex("""(-?\d+(?:\.\d+)?)(\s*[A-Za-z°]*)""")
