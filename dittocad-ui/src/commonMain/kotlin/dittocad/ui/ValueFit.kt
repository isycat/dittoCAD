package dittocad.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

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
    val written = Written.of(whole)
    val rounded = (written.fraction.length - 1 downTo 0).asSequence().map(written::toDecimals)
    val long = written.integer.length > FIGURES
    val figures = (FIGURES downTo 1).asSequence().takeWhile { long }.map(written::toFigures)
    return (rounded + figures).map { it + "…" + unit }
}

/**
 * A plain number as written, worked on as its digits: rounded half away from nought, as a person rounds, on every
 * platform the window runs on, the browser's included, which has no decimal numbers of its own.
 */
private class Written(val negative: Boolean, val integer: String, val fraction: String) {
    /** Rounded to [kept] decimals, written out whole: "-17.3" for -17.32 to one. */
    fun toDecimals(kept: Int): String {
        val digits = roundedDigits(integer + fraction.take(kept), fraction.getOrNull(kept)).first
        val whole = digits.dropLast(kept).ifEmpty { "0" }
        val written = if (kept == 0) whole else whole + "." + digits.takeLast(kept)
        return signed(written, digits.any { it != '0' })
    }

    /** Rounded to [kept] figures, written with its power of ten: "1.23E+8" for 123456789 to three. */
    fun toFigures(kept: Int): String {
        val all = integer + fraction
        val (digits, carried) = roundedDigits(all.take(kept), all.getOrNull(kept))
        val power = integer.length - 1 + if (carried) 1 else 0
        val shown = digits.take(kept)
        val mantissa = if (kept == 1) shown else shown.first() + "." + shown.drop(1)
        return signed("${mantissa}E+$power", true)
    }

    private fun signed(written: String, nonzero: Boolean) = if (negative && nonzero) "-$written" else written

    companion object {
        fun of(whole: String): Written {
            val negative = whole.startsWith("-")
            val unsigned = whole.removePrefix("-")
            val integer = unsigned.substringBefore('.').trimStart('0').ifEmpty { "0" }
            return Written(negative, integer, unsigned.substringAfter('.', ""))
        }

        /**
         * [digits] with one added at their last place where the [next] digit after them is five or more, and whether that
         * carried past their first: "999" and '5' make "1000".
         */
        fun roundedDigits(digits: String, next: Char?): Pair<String, Boolean> {
            if (next == null || next < '5') return digits to false
            val raised = digits.toCharArray()
            var at = raised.lastIndex
            while (at >= 0 && raised[at] == '9') raised[at--] = '0'
            if (at >= 0) {
                raised[at] = raised[at] + 1
                return raised.concatToString() to false
            }
            return "1" + raised.concatToString() to true
        }
    }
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
