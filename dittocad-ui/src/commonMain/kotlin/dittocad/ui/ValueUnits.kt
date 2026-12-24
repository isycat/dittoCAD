package dittocad.ui

import androidx.compose.ui.text.TextRange
import dittocad.code.units.Unit as ValueUnit

/**
 * What focusing a value selects in [text]: all of it but its unit, as "18" of "18 mm", "60" of "60%" and "e1e2ea" of
 * "#e1e2ea", so what is typed replaces the value and the unit stays.
 */
internal fun valueRange(text: String): TextRange {
    val start = if (text.startsWith(LEADING_UNIT)) LEADING_UNIT.length else 0
    val end = TRAILING_UNIT.matchEntire(text)?.groups?.get(1)?.range?.let { it.last + 1 } ?: text.length
    return TextRange(start, end.coerceAtLeast(start))
}

// A value with a unit after a space, or a percent sign after it, the value first.
private val TRAILING_UNIT = Regex("""(.*\S)(?:\s+[A-Za-z°µ]+|\s*%)""")

// A colour's code stands after its hash, as a value after its unit.
private const val LEADING_UNIT = "#"

/**
 * The unit in [text] that one typed just before the caret, at [caret], takes the place of: " mm" of "25 cm mm", typed
 * over the "20" of "20 mm", "%" of "50%%" and the first "#" of "##ffffff"; null where no unit was typed over one shown.
 */
internal fun unitTypedOver(text: String, caret: Int): TextRange? = when {
    text.startsWith(LEADING_UNIT + LEADING_UNIT) -> TextRange(0, LEADING_UNIT.length)
    caret < text.length && UNIT_ALONE.matches(text.substring(caret)) && VALUE_WITH_UNIT.containsMatchIn(text.substring(0, caret)) ->
        TextRange(caret, text.length)
    else -> null
}

private val ANY_UNIT = (ValueUnit.entries.map { it.symbol } + listOf("°", "%")).joinToString("|", "(?:", ")") { Regex.escape(it) }
private val UNIT_ALONE = Regex("""\s*$ANY_UNIT\s*""")

// A number, not the digits a name ends in, or what brackets hold, with a unit typed after it.
private val VALUE_WITH_UNIT = Regex("""(?:(?:^|[^\p{L}\d_.])(?:\d+\.?\d*|\.\d+)|\))\s*$ANY_UNIT$""")
