package dittocad.code.units

import dittocad.numbers.AngleUnit
import dittocad.numbers.LengthUnit
import dittocad.numbers.Notation
import dittocad.numbers.Real
import kotlin.math.abs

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

/**
 * A unit a quantity can be written in, and its size in the model's base units (millimetres and radians): the exact
 * units of `dittocad-numbers`, their symbols and [exact] sizes (an inch is 127/5 mm, a degree π/180), with the size
 * as the double evaluation caches.
 */
enum class Unit(val symbol: String, val dimension: Dimension, val exact: Real) {
    MILLIMETRE(LengthUnit.MILLIMETRE),
    CENTIMETRE(LengthUnit.CENTIMETRE),
    METRE(LengthUnit.METRE),
    INCH(LengthUnit.INCH),
    FOOT(LengthUnit.FOOT),
    DEGREE(AngleUnit.DEGREE),
    RADIAN(AngleUnit.RADIAN),
    ;

    constructor(length: LengthUnit) : this(length.symbol, Dimension.LENGTH, Real.of(length.millimetres))

    constructor(angle: AngleUnit) : this(angle.symbol, Dimension.ANGLE, angle.radians)

    /** The size as the double evaluation caches: the nearest double to [exact]. */
    val size: Double = exact.toDouble()

    companion object {
        fun bySymbol(symbol: String): Unit? = if (symbol == "°") DEGREE else entries.firstOrNull { it.symbol == symbol }
    }
}

/** A value in base units with its dimension. Arithmetic checks dimensions as it goes. */
data class Quantity(val value: Double, val dimension: Dimension) {
    operator fun plus(other: Quantity): Quantity {
        require(dimension == other.dimension) { "cannot add ${other.shown} to $shown" }
        return Quantity(value + other.value, dimension)
    }

    operator fun minus(other: Quantity): Quantity {
        require(dimension == other.dimension) { "cannot subtract ${other.shown} from $shown" }
        return Quantity(value - other.value, dimension)
    }

    operator fun times(other: Quantity) = Quantity(value * other.value, dimension + other.dimension)

    operator fun div(other: Quantity) = Quantity(value / other.value, dimension - other.dimension)

    operator fun unaryMinus() = Quantity(-value, dimension)

    /** The value in [unit], which must share this quantity's dimension. */
    fun inUnit(unit: Unit): Double {
        require(unit.dimension == dimension) { "$shown is not measured in ${unit.symbol}" }
        return value / unit.size
    }

    fun isCloseTo(other: Quantity, relative: Double = 1e-12): Boolean =
        dimension == other.dimension && abs(value - other.value) <= relative * maxOf(1.0, abs(value))

    /** The value as a cache key: every bit of it, so values a display would round alike never share a result. */
    val key: String get() = "${value.toRawBits()}:${dimension.length}:${dimension.angle}"

    /** The value as [notation] writes it, in its units: a length, area, volume, angle or plain number. */
    fun written(notation: Notation): String = when (dimension) {
        Dimension.LENGTH -> notation.length(value)
        Dimension.AREA -> notation.area(value)
        Dimension.VOLUME -> notation.volume(value)
        Dimension.ANGLE -> notation.angle(value)
        Dimension.NONE -> notation.number(value)
        else -> "${notation.number(value)} ($dimension)"
    }

    private val shown: String get() = written(Notation.DEFAULT)

    /** The value as typed, back from the double that holds it: see [Notation.TYPED]. */
    override fun toString(): String = written(Notation.TYPED)

    companion object {
        fun of(value: Double, unit: Unit) = Quantity(value * unit.size, unit.dimension)

        fun length(millimetres: Double) = Quantity(millimetres, Dimension.LENGTH)

        fun number(value: Double) = Quantity(value, Dimension.NONE)
    }
}
