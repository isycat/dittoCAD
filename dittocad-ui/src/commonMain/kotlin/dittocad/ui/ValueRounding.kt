package dittocad.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import dittocad.numbers.Precision

/** Whether [text] is a plain number in the units shown, or with no unit: it reads as its value alone. */
internal fun isPlainAsShown(text: String): Boolean = PLAIN_NUMBER.matchEntire(text)?.let { number ->
    number.groupValues[2].trim().let { it.isEmpty() || it == Units.length.symbol || it == Units.angle.symbol || it == Units.angle.sign }
} ?: false

/** [text] as the app shows it: a plain number, with or without its unit, rounded to the document's [places] where it has more. */
internal fun shownAt(text: String, places: Int): String {
    val number = PLAIN_NUMBER.matchEntire(text.trim()) ?: return text
    val written = Written.of(number.groupValues[1])
    // A small value to its first three figures, as the one formatter writes it.
    val kept = maxOf(places, written.smallPlaces)
    if (written.fraction.length <= kept) return text
    return written.toDecimals(kept).let { if ('.' in it) it.trimEnd('0').trimEnd('.') else it } + number.groupValues[2]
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
        val digits = roundedDigits(integer + fraction.take(kept), fraction.getOrNull(kept))
        val whole = digits.dropLast(kept).ifEmpty { "0" }
        val written = if (kept == 0) whole else whole + "." + digits.takeLast(kept)
        return if (negative && digits.any { it != '0' }) "-$written" else written
    }

    companion object {
        fun of(whole: String): Written {
            val negative = whole.startsWith("-")
            val unsigned = whole.removePrefix("-")
            val integer = unsigned.substringBefore('.').trimStart('0').ifEmpty { "0" }
            return Written(negative, integer, unsigned.substringAfter('.', ""))
        }

        /** [digits] with one added at their last place where the [next] digit after them is five or more: "999" and '5' make "1000". */
        fun roundedDigits(digits: String, next: Char?): String {
            if (next == null || next < '5') return digits
            val raised = digits.toCharArray()
            var at = raised.lastIndex
            while (at >= 0 && raised[at] == '9') raised[at--] = '0'
            if (at < 0) return "1" + raised.concatToString()
            raised[at] = raised[at] + 1
            return raised.concatToString()
        }
    }
}

private val PLAIN_NUMBER = Regex("""(-?\d+(?:\.\d+)?)(\s*(?:[A-Za-z]+|°)?)""")
