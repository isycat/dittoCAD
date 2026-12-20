package dittocad.numbers

/**
 * The one formatter: how every number a user sees is written, in which units and to how many digits. Each value is
 * correctly rounded from its exact value (a double's exact binary value, a rational, or a real's certified enclosure),
 * halves away from zero, with no exponent notation, no trailing zeros and no sign on zero. Values arrive in the model's
 * units, millimetres and radians, and are written in this notation's. Where [lengthUnitShown] is false a length goes
 * without its unit, as on a drawing whose unit is stated once; areas and volumes keep theirs. An angle reads with its
 * sign, as 90°, unless it is written [forTyping], as an expression is typed and kept, 90 deg.
 */
data class Notation(
    val lengthUnit: LengthUnit = LengthUnit.MILLIMETRE,
    val angleUnit: AngleUnit = AngleUnit.DEGREE,
    val precision: Precision = Precision.DEFAULT,
    val lengthUnitShown: Boolean = true,
    val forTyping: Boolean = false,
) {
    /** A plain number, with no unit. */
    fun number(value: Double): String = decimalOf(value, Rational.ONE, precision)

    fun length(millimetres: Double): String = measured(decimalOf(millimetres, lengthUnit.millimetres, lengthPrecision), 1)

    fun area(squareMillimetres: Double): String =
        measured(decimalOf(squareMillimetres, lengthUnit.millimetres.pow(AREA_POWER), precision), AREA_POWER)

    fun volume(cubicMillimetres: Double): String =
        measured(decimalOf(cubicMillimetres, lengthUnit.millimetres.pow(VOLUME_POWER), precision), VOLUME_POWER)

    fun angle(radians: Double): String {
        val size = angleUnit.radians.rational
        val text = if (size != null) decimalOf(radians, size, precision) else decimalOf(Real.of(radians) / angleUnit.radians, precision)
        return angled(text)
    }

    fun number(value: Real): String = decimalOf(value, precision)

    fun length(millimetres: Real): String = measured(decimalOf(millimetres / Real.of(lengthUnit.millimetres), lengthPrecision), 1)

    /** [precision] for lengths: to the micrometre in inches too, where it is to the micrometre (regression case 317). */
    private val lengthPrecision: Precision get() = precision.forLength(lengthUnit)

    fun area(squareMillimetres: Real): String =
        measured(decimalOf(squareMillimetres / Real.of(lengthUnit.millimetres.pow(AREA_POWER)), precision), AREA_POWER)

    fun volume(cubicMillimetres: Real): String =
        measured(decimalOf(cubicMillimetres / Real.of(lengthUnit.millimetres.pow(VOLUME_POWER)), precision), VOLUME_POWER)

    fun angle(radians: Real): String = angled(decimalOf(radians / angleUnit.radians, precision))

    // [text], a number of [angleUnit], with its unit: as typed, or as read.
    private fun angled(text: String): String = if (forTyping) "$text ${angleUnit.symbol}" else "$text${angleUnit.sign}"

    /** [text] with the length unit raised to [power]: mm, mm², mm³. */
    private fun measured(text: String, power: Int): String =
        if (power == 1 && !lengthUnitShown) text else "$text ${lengthUnit.symbol}${SUPERSCRIPTS.getValue(power)}"

    companion object {
        /** Millimetres and degrees, to the micrometre. */
        val DEFAULT = Notation()

        /** Values someone typed, written back as typed: see [Precision.TYPED]. */
        val TYPED = Notation(precision = Precision.TYPED, forTyping = true)

        /** Sizes drawn on the model: lengths without the part's unit, which the status line states once. */
        val ON_MODEL = Notation(lengthUnitShown = false)
    }
}

private const val AREA_POWER = 2
private const val VOLUME_POWER = 3
private val SUPERSCRIPTS = mapOf(1 to "", AREA_POWER to "²", VOLUME_POWER to "³")

/** A point's coordinates, [millimetres] each, the length unit written once after the last: "90, -18, 0 mm". */
fun Notation.coordinates(vararg millimetres: Double): String {
    val bare = copy(lengthUnitShown = false)
    return millimetres.joinToString(", ") { bare.length(it) } + if (lengthUnitShown) " ${lengthUnit.symbol}" else ""
}
