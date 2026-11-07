package dittocad.model.units

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.round

/** The physical dimension of a quantity, as powers of length and angle. */
data class Dimension(val length: Int, val angle: Int) {
    operator fun plus(other: Dimension) = Dimension(length + other.length, angle + other.angle)

    operator fun minus(other: Dimension) = Dimension(length - other.length, angle - other.angle)

    override fun toString(): String = when (this) {
        NONE -> "a plain number"
        LENGTH -> "a length"
        AREA -> "an area"
        VOLUME -> "a volume"
        ANGLE -> "an angle"
        else -> "length^$length angle^$angle"
    }

    companion object {
        val NONE = Dimension(0, 0)
        val LENGTH = Dimension(1, 0)
        val AREA = Dimension(2, 0)
        val VOLUME = Dimension(3, 0)
        val ANGLE = Dimension(0, 1)
    }
}

/** A unit a quantity can be written in, and its size in the model's base units (millimetres and radians). */
enum class Unit(val symbol: String, val dimension: Dimension, val size: Double) {
    MILLIMETRE("mm", Dimension.LENGTH, 1.0),
    CENTIMETRE("cm", Dimension.LENGTH, MM_PER_CM),
    METRE("m", Dimension.LENGTH, MM_PER_M),
    INCH("in", Dimension.LENGTH, MM_PER_INCH),
    FOOT("ft", Dimension.LENGTH, MM_PER_INCH * INCHES_PER_FOOT),
    DEGREE("deg", Dimension.ANGLE, PI / DEGREES_PER_HALF_TURN),
    RADIAN("rad", Dimension.ANGLE, 1.0),
    ;

    companion object {
        fun bySymbol(symbol: String): Unit? = entries.firstOrNull { it.symbol == symbol }
    }
}

private const val MM_PER_CM = 10.0
private const val MM_PER_M = 1000.0
private const val MM_PER_INCH = 25.4
private const val INCHES_PER_FOOT = 12.0
private const val DEGREES_PER_HALF_TURN = 180.0

/** A value in base units with its dimension. Arithmetic checks dimensions as it goes. */
data class Quantity(val value: Double, val dimension: Dimension) {
    operator fun plus(other: Quantity): Quantity {
        require(dimension == other.dimension) { "cannot add $other to $this" }
        return Quantity(value + other.value, dimension)
    }

    operator fun minus(other: Quantity): Quantity {
        require(dimension == other.dimension) { "cannot subtract $other from $this" }
        return Quantity(value - other.value, dimension)
    }

    operator fun times(other: Quantity) = Quantity(value * other.value, dimension + other.dimension)

    operator fun div(other: Quantity) = Quantity(value / other.value, dimension - other.dimension)

    operator fun unaryMinus() = Quantity(-value, dimension)

    /** The value in [unit], which must share this quantity's dimension. */
    fun inUnit(unit: Unit): Double {
        require(unit.dimension == dimension) { "$this is not measured in ${unit.symbol}" }
        return value / unit.size
    }

    fun isCloseTo(other: Quantity, relative: Double = 1e-12): Boolean =
        dimension == other.dimension && abs(value - other.value) <= relative * maxOf(1.0, abs(value))

    override fun toString(): String = when (dimension) {
        Dimension.LENGTH -> "${format(value)} mm"
        Dimension.ANGLE -> "${format(inUnit(Unit.DEGREE))} deg"
        Dimension.NONE -> format(value)
        else -> "${format(value)} ($dimension)"
    }

    companion object {
        fun of(value: Double, unit: Unit) = Quantity(value * unit.size, unit.dimension)

        fun length(millimetres: Double) = Quantity(millimetres, Dimension.LENGTH)

        fun number(value: Double) = Quantity(value, Dimension.NONE)
    }
}

/** A number written without trailing zeros, so 10.0 reads as 10 and 2.5 as 2.5. */
fun format(value: Double): String {
    val rounded = round(value * DISPLAY_SCALE) / DISPLAY_SCALE
    val text = rounded.toString()
    return if (text.endsWith(".0")) text.dropLast(2) else text
}

private const val DISPLAY_SCALE = 1e9
