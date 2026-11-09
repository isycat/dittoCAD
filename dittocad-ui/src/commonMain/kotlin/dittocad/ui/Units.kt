package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.numbers.AngleUnit
import dittocad.numbers.LengthUnit
import dittocad.numbers.Notation
import dittocad.code.units.Unit as MeasureUnit

/**
 * The units the interface shows and takes lengths and angles in: the one place that says so. Everything a user reads
 * or types goes through here: how numbers are written, the unit a bare number is taken in, the unit chip, the status
 * line, the steps a drag snaps to. The model keeps millimetres and radians inside, exactly, and 25.4 mm is an inch
 * exactly, so inches are a change here and in the document's own choice of unit (owner report 80), not a rewrite.
 */
object Units {
    /** The unit lengths are shown and typed in. */
    val length: LengthUnit = LengthUnit.MILLIMETRE

    /** The unit angles are shown and typed in. */
    val angle: AngleUnit = AngleUnit.DEGREE

    /** How numbers are written with their units. */
    val shown: Notation get() = Notation(lengthUnit = length, angleUnit = angle)

    /** How lengths are written on the model, where the unit is stated once and each length goes without it. */
    val onModel: Notation get() = shown.copy(lengthUnitShown = false)

    /** The unit a number written without one is taken in, where a quantity of [dimension] is wanted. */
    fun takenFor(dimension: Dimension?): MeasureUnit? = when (dimension) {
        Dimension.LENGTH -> MeasureUnit.entries.first { it.dimension == Dimension.LENGTH && it.symbol == length.symbol }
        Dimension.ANGLE -> MeasureUnit.entries.first { it.dimension == Dimension.ANGLE && it.symbol == angle.symbol }
        else -> null
    }

    /** One of [length] in millimetres, the model's unit. */
    val millimetresPerLength: Double get() = length.millimetres.toDouble()
}
