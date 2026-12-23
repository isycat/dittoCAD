package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.code.ExactQuantity
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.model.document.Document
import dittocad.numbers.AngleUnit
import dittocad.numbers.LengthUnit
import dittocad.numbers.Message
import dittocad.numbers.Notation
import dittocad.numbers.Precision
import dittocad.code.units.Unit as MeasureUnit

/**
 * The units the interface shows and takes lengths and angles in: the one place that says so. Everything a user reads
 * or types goes through here: how numbers are written, the unit a bare number is taken in, the unit chip, the status
 * line, the steps a drag snaps to. The model keeps millimetres and radians inside, exactly, and 25.4 mm is an inch
 * exactly, so inches are a change here and in the document's own choice of unit (regression case 80), not a rewrite.
 */
object Units {
    /** The unit lengths are shown and typed in. */
    val length: LengthUnit = LengthUnit.MILLIMETRE

    /** The unit angles are shown and typed in. */
    val angle: AngleUnit = AngleUnit.DEGREE

    /** How numbers are written with their units. */
    val shown: Notation get() = Notation(lengthUnit = length, angleUnit = angle, precision = precision)

    /**
     * The places the document shown sets its sizes to (regression case 317), within what a document may set: at least four,
     * a thou's (report 353).
     */
    var decimals: Int by mutableStateOf(Document.DECIMALS)

    private val precision: Precision get() = decimals.coerceIn(Document.DECIMALS, Document.MOST_DECIMALS).let { places ->
        Precision.DEFAULT.copy(decimals = places, finest = maxOf(RESOLVED, places))
    }

    // Two points nearer than this many places of a millimetre are one: a size below it is nothing, not a size to show.
    internal const val RESOLVED = 7

    /**
     * How a drag, a pick or a new dimension writes a size: to the fewest places a document shows, [Document.DECIMALS],
     * so what is written is what is shown, trailing zeros trimmed.
     */
    val written: Notation get() =
        shown.copy(
            precision = Precision(decimals = Document.DECIMALS, significant = 1, finest = Document.DECIMALS, ofMillimetres = true),
            forTyping = true,
        )

    /** A scale, or a share of a whole, as a drag writes it: to a thousandth, trailing zeros trimmed, as 0.5 or 1. */
    fun share(value: Double): String = shareNotation.number(value)

    private val shareNotation = Notation(precision = Precision(decimals = SHARE_PLACES, significant = 1, finest = SHARE_PLACES))
    private const val SHARE_PLACES = 3

    /** How a value is written back as typed, in the units shown: to the 15 significant digits a double holds. */
    private val typedNotation: Notation get() = shown.copy(precision = Precision.TYPED, forTyping = true)

    /** [value] written as a value is typed, as `25.4 mm`; null for a kind of value typing has no unit for, an area. */
    fun typed(value: ExactQuantity): String? = value.takeIf { it.dimension in TYPED_DIMENSIONS }?.written(typedNotation)

    /** [value] written as typed, from its double, where it has no exact value. */
    fun typed(value: Quantity): String? = value.takeIf { it.dimension in TYPED_DIMENSIONS }?.written(typedNotation)

    private val TYPED_DIMENSIONS = setOf(Dimension.LENGTH, Dimension.ANGLE, Dimension.NONE)

    /** [message] as the user reads it: its sizes in the units shown. */
    fun written(message: Message): String =
        FailureWords.said(message.written(shown.copy(precision = precision.copy(finest = maxOf(Precision.DEFAULT.finest, decimals)))))

    /** How lengths are written on the model, where the unit is stated once and each length goes without it. */
    val onModel: Notation get() = onModelOf(shown)

    /** [shown], how numbers are written with their units, as lengths are written on the model. */
    fun onModelOf(shown: Notation): Notation = shown.copy(lengthUnitShown = false)

    /** The unit a number written without one is taken in, where a quantity of [dimension] is wanted. */
    fun takenFor(dimension: Dimension?): MeasureUnit? = when (dimension) {
        Dimension.LENGTH -> MeasureUnit.entries.first { it.dimension == Dimension.LENGTH && it.symbol == length.symbol }
        Dimension.ANGLE -> MeasureUnit.entries.first { it.dimension == Dimension.ANGLE && it.symbol == angle.symbol }
        else -> null
    }

    /** One of [length] in millimetres, the model's unit. */
    val millimetresPerLength: Double get() = length.millimetres.toDouble()
}
