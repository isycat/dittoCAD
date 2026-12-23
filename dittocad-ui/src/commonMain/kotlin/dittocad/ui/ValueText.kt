package dittocad.ui

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import dittocad.numbers.LengthUnit
import dittocad.numbers.withoutFloatNoise
import androidx.compose.material3.Text as MaterialText

/*
 * How every value is drawn, one way wherever it shows (owner, 2026-12-09): an angle in degrees with the degree sign
 * against its number, 90°, never "90 deg"; any other unit smaller than its number, a narrow space before it, 10 mm. The
 * app's own [Text] draws every text through [valueText], a value's box through [UnitStyling], and what is drawn on the
 * model through [valueText] too, so no value is drawn another way (ValueTextTest checks that no file draws text past
 * them).
 */

/**
 * [text] with each angle written in degrees ("90 deg", "90deg") written with the degree sign, "90°": how a value's box
 * shows an angle it holds, and what typing in it keeps where it is typed so. The parser reads both alike.
 */
fun degreeSigned(text: String): String = if ("deg" !in text) text else valueText(text, NO_UNITS).text

/** [definition] as a value's box holds it to type in: [degreeSigned], and with no digits only a double writes. */
internal fun definitionShown(definition: String): String = degreeSigned(withoutFloatNoise(definition))

/**
 * [text] as a value is drawn: [degreeSigned], each other unit after a number at [UNIT_SIZE] of its size, a narrow space
 * between them. [units] says which words after a number are units: in a value's box, every unit a value can be typed
 * in; anywhere else, those values are written in, so a word such as "in" after a count stays a word.
 */
fun valueText(text: String, units: Regex = SHOWN_UNITS): AnnotatedString = valueText(AnnotatedString(text), units)

/**
 * [valueText] of a label drawn on the model every frame, kept from the last frames it was drawn in: a frame that draws
 * the same sizes makes nothing new for them. Drawn on the window's thread alone.
 */
fun labelText(text: String): AnnotatedString = Labels.of(text)

/** The labels the last frames drew on the model, each as it was drawn: no other text there is read by its semantics. */
fun labelsDrawn(): Set<String> = Labels.drawn()

/**
 * The labels made lately, in two generations: one asked for again while in the newer begins the next, the older let go.
 * Every label drawn is asked for more than once a frame, measured and then drawn, so a generation ends within a frame
 * and the two hold only what the last frames drew, however many sizes a drag runs through: never a count chosen.
 */
private object Labels {
    private var newer = HashMap<String, AnnotatedString>()
    private var older = HashMap<String, AnnotatedString>()

    fun of(text: String): AnnotatedString {
        newer[text]?.let { made ->
            older = newer
            newer = HashMap()
            newer[text] = made
            return made
        }
        val made = older[text] ?: valueText(text)
        newer[text] = made
        return made
    }

    fun drawn(): Set<String> = (older.values + newer.values).mapTo(LinkedHashSet()) { it.text }
}

/** [valueText] of text already styled, as a link's or a search's lit words: its styles kept, on what it adds too. */
fun valueText(text: AnnotatedString, units: Regex = SHOWN_UNITS): AnnotatedString {
    val signed = rewritten(text, DEGREES.findAll(text.text).map { Edit(it.groups[GAP]!!.range.first, it.range.last + 1, "°") })
    val found = units.findAll(signed.text).toList()
    if (found.isEmpty()) return signed
    val spaced = found.map { Edit(it.groups[GAP]!!.range.first, it.groups[UNIT]!!.range.first, NARROW_SPACE.toString()) }
    return rewritten(signed, spaced.asSequence()).let { done ->
        // Each unit now stands where the edits before it moved it.
        val shifts = spaced.runningFold(0) { by, edit -> by + edit.with.length - (edit.end - edit.start) }
        AnnotatedString.Builder(done).apply {
            found.forEachIndexed { at, match ->
                val unit = match.groups[UNIT]!!.range
                addStyle(UNIT_STYLE, unit.first + shifts[at + 1], unit.last + 1 + shifts[at + 1])
            }
        }.toAnnotatedString()
    }
}

/** A stretch [start] until [end] of a text written [with] instead. */
private class Edit(val start: Int, val end: Int, val with: String)

/**
 * [text] with each of [edits], in order and apart, made: what each writes takes the styles over the place it starts,
 * so a link, a lit word or an underline runs on through it unbroken.
 */
private fun rewritten(text: AnnotatedString, edits: Sequence<Edit>): AnnotatedString {
    val all = edits.toList()
    if (all.isEmpty()) return text
    return AnnotatedString.Builder().apply {
        var at = 0
        all.forEach { edit ->
            append(text.subSequence(at, edit.start))
            val over = text.spanStyles.filter { it.start <= edit.start && edit.start < it.end }
            append(AnnotatedString(edit.with, over.map { AnnotatedString.Range(it.item, 0, edit.with.length) }))
            at = edit.end
        }
        append(text.subSequence(at, text.length))
    }.toAnnotatedString()
}

/**
 * Draws a value's box's text as [valueText] draws a value, each character where it was typed so the caret keeps its
 * place: a unit smaller, the space before it narrow. Its box shows "°" itself ([degreeSigned]), never turned from "deg"
 * under the caret. [units] are those of [valueText]: every unit a value is typed in, in a value's box.
 */
internal fun unitStyled(text: AnnotatedString, units: Regex = TYPED_UNITS): AnnotatedString {
    val found = units.findAll(text.text).toList()
    if (found.isEmpty()) return text
    return AnnotatedString.Builder(text).apply {
        found.forEach { match ->
            val unit = match.groups[UNIT]!!.range
            addStyle(UNIT_STYLE, unit.first, unit.last + 1)
        }
    }.toAnnotatedString().let { styled ->
        // The space before each unit drawn narrow, one character for one, so every offset stays.
        val gaps = found.mapNotNull { it.groups[GAP]!!.range.takeUnless(IntRange::isEmpty) }
        if (gaps.isEmpty()) {
            styled
        } else {
            rewritten(
                styled,
                gaps.asSequence().map {
                    Edit(it.first, it.last + 1, NARROW_SPACE.toString().repeat(it.count()))
                },
            )
        }
    }
}

/** [unitStyled] over another transformation's text: the two together, its mapping kept, as each keeps the length. */
internal class UnitStyling(private val under: VisualTransformation = VisualTransformation.None, private val units: Regex = TYPED_UNITS) :
    VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val inner = under.filter(text)
        return TransformedText(unitStyled(inner.text, units), inner.offsetMapping)
    }

    override fun equals(other: Any?) = other is UnitStyling && other.under == under && other.units == units

    override fun hashCode() = under.hashCode() * 31 + units.hashCode()
}

/** [UnitStyling] for a text box that is not a value's, as a name's: only the units values are written in are units. */
internal val WRITTEN_UNITS: Regex get() = SHOWN_UNITS

/**
 * The app's text: Material's, every value in it drawn as [valueText] draws one. Every text in the app is drawn by this
 * or by [valueText] (ValueTextTest), so a unit looks the same wherever it shows.
 */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current,
) {
    // Text with no value in it is drawn as it is, the way plain text is laid out.
    val drawn = remember(text) { valueText(text).takeIf { it.text != text || it.spanStyles.isNotEmpty() } }
    if (drawn == null) {
        MaterialText(
            text,
            modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight,
            fontFamily = fontFamily, letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign,
            lineHeight = lineHeight, overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines,
            onTextLayout = onTextLayout, style = style,
        )
    } else {
        MaterialText(
            drawn,
            modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight,
            fontFamily = fontFamily, letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign,
            lineHeight = lineHeight, overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines,
            onTextLayout = onTextLayout, style = style,
        )
    }
}

/** [Text] of text already styled. */
@Composable
fun Text(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    inlineContent: Map<String, InlineTextContent> = mapOf(),
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = LocalTextStyle.current,
) = MaterialText(
    remember(text) { valueText(text) },
    modifier = modifier, color = color, fontSize = fontSize, fontStyle = fontStyle, fontWeight = fontWeight,
    fontFamily = fontFamily, letterSpacing = letterSpacing, textDecoration = textDecoration, textAlign = textAlign,
    lineHeight = lineHeight, overflow = overflow, softWrap = softWrap, maxLines = maxLines, minLines = minLines,
    inlineContent = inlineContent, onTextLayout = onTextLayout, style = style,
)

/** How big a unit is drawn beside its number, of the number's size. */
val UNIT_SIZE = 0.8.em

/** The space between a number and its unit: a narrow one, that never breaks the line between them. */
val NARROW_SPACE: Char = Char(0x202F)

private val UNIT_STYLE = SpanStyle(fontSize = UNIT_SIZE)

// No unit at all: what is left of [valueText] is the degree sign.
private val NO_UNITS = Regex("""(?!)""")

private const val NO_BREAK_SPACE = 0xA0
private const val UNIT = "unit"
private const val GAP = "gap"

// An angle in degrees as typed: a number standing on its own (never the end of a name, as angle_45deg), then deg on its
// own. Its last digit, then whatever space, is where the degree sign goes.
private val DEGREES = Regex("""$NUMBER\d(?<$GAP>\s*)deg(?![\p{L}\d_])""")

// A number standing on its own: not the digits at the end of a name or a file's name (len_10mm, part2.step). Its last
// digit (or the mark of a number cut short) comes after this.
private const val NUMBER = """(?<![\p{L}_\d.])(?:\d+\.)?\d*"""

// The units after a number: its last digit (or the mark of a number cut short), whatever space between, then the unit
// on its own, the area and volume marks after a length's the unit's too.
private fun unitsAfterNumber(symbols: List<String>): Regex {
    val units = symbols.joinToString("|") { Regex.escape(it) }
    val gap = "[ ${Char(NO_BREAK_SPACE)}$NARROW_SPACE]?"
    return Regex("""$NUMBER[\d…](?<$GAP>$gap)(?<$UNIT>(?:$units)[²³]?)(?![\p{L}\d_])""")
}

// Typed in a box, any unit a value can be typed in. Written by the app, the lengths and angles it writes values in; an
// inch's "in" only where lengths are written in inches, so "3 in the list" stays words.
private val TYPED_UNITS = unitsAfterNumber(LengthUnit.entries.map { it.symbol } + "rad")
private val SHOWN_UNITS: Regex = unitsAfterNumber(
    LengthUnit.entries.filter { it != LengthUnit.INCH || Units.length == LengthUnit.INCH }.map { it.symbol } + "rad",
)
