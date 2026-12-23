package dittocad.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import dittocad.numbers.Precision

/**
 * What a value's box shows of [text] in the [room] it leaves it, in pixels, where that is not the text itself: a plain
 * number to the document's [places], as the rest of the app shows it, and to fewer only where those do not fit, marked
 * "…" as cut short. One being typed in is never shortened, the rest of it scrolls into view. Every value is drawn in its
 * one [style], never smaller to fit (owner, 2026-12-09: the inspector's boxes each drew theirs a different size), and
 * never cut away to nothing (owner, 2026-11-20: a point's x and y showed empty). The whole of it is back as the box
 * takes the keyboard, and the box keeps its width whatever it holds.
 */
internal fun fitValue(text: String, style: TextStyle, room: Int, measurer: TextMeasurer, places: Int): String? {
    fun fits(written: String) = measurer.measure(valueText(written), style, maxLines = 1, softWrap = false).size.width <= room
    if (room <= 0) return null
    shownAt(text, places).let { if (fits(it)) return it.takeIf { shown -> shown != text } }
    return shortenings(text, places).firstOrNull(::fits) ?: shortenings(text, places).lastOrNull()
}

/** Whether [text] is a plain number in the units shown, or with no unit: it reads as its value alone. */
internal fun isPlainAsShown(text: String): Boolean = PLAIN_NUMBER.matchEntire(text)?.let { number ->
    number.groupValues[2].trim().let { it.isEmpty() || it == Units.length.symbol || it == Units.angle.symbol || it == Units.angle.sign }
} ?: false

/** [text] as a value's box shows it whole: a plain number rounded to the document's [places] where it has more. */
internal fun shownAt(text: String, places: Int): String = shortenings(text, places).firstOrNull()?.takeIf { '…' !in it } ?: text

/**
 * [text], a plain number with or without its unit, rounded to the document's [places] where it has more, then to fewer
 * and fewer decimals, then, for one too long even whole, to fewer and fewer figures written with its power of ten; each
 * past the document's places marked as cut short. Last come the same without the unit, where it is the unit lengths
 * are shown in.
 */
internal fun shortenings(text: String, places: Int = 0): Sequence<String> {
    val number = PLAIN_NUMBER.matchEntire(text.trim()) ?: return emptySequence()
    val (whole, unit) = number.groupValues[1] to number.groupValues[2]
    val written = Written.of(whole)
    // As the app shows it: a small value to its first three figures, as the one formatter writes it.
    val kept = maxOf(places, written.smallPlaces)
    val asShown = sequenceOf(written.toDecimals(kept).let { if ('.' in it) it.trimEnd('0').trimEnd('.') else it } + unit)
        .filter { written.fraction.length > kept }
    val rounded = (minOf(places, written.fraction.length) - 1 downTo 0).asSequence().map(written::toDecimals)
    val long = written.integer.length > FIGURES
    val figures = (FIGURES downTo 1).asSequence().takeWhile { long }.map(written::toFigures)
    // Too long even so, a length in the unit lengths are shown in goes without it, as a point's x, y and z always do.
    val bare = when (unit.trim()) {
        Units.length.symbol -> asShown.map { it.removeSuffix(unit) } + (rounded + figures).map { "$it…" }
        else -> emptySequence()
    }
    return asShown + (rounded + figures).map { it + "…" + unit } + bare
}

/**
 * A plain number as written, worked on as its digits: rounded half away from nought, as a person rounds, on every
 * platform the window runs on, the browser's included, which has no decimal numbers of its own.
 */
private class Written(val negative: Boolean, val integer: String, val fraction: String) {
    /** The places its first three figures take where it is less than one, none finer than two points are told apart. */
    val smallPlaces: Int = if (integer == "0") {
        minOf(fraction.indexOfFirst { it != '0' } + Precision.DEFAULT.significant, Units.RESOLVED)
    } else {
        0
    }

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

/** The most figures a number too long even whole is first written with. */
private const val FIGURES = 4

private val PLAIN_NUMBER = Regex("""(-?\d+(?:\.\d+)?)(\s*(?:[A-Za-z]+|°)?)""")
