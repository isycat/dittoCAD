package dittocad.numbers

/** A unit lengths are written in, and its size in millimetres, the model's unit of length, exactly. */
enum class LengthUnit(val symbol: String, val millimetres: Rational) {
    MILLIMETRE("mm", Rational.ONE),
    CENTIMETRE("cm", Rational.of(MM_PER_CM)),
    METRE("m", Rational.of(MM_PER_M)),

    /** 25.4 mm, by the international inch of 1959. */
    INCH("in", Rational.of(MM_PER_INCH_TIMES_FIVE, FIVE)),
    FOOT("ft", Rational.of(MM_PER_INCH_TIMES_FIVE * INCHES_PER_FOOT, FIVE)),
    ;

    /**
     * How many more places after the point a length in this unit needs to say as much as one in millimetres: the
     * power of ten its size in millimetres reaches, 0 for millimetres, 1 for centimetres, 2 for inches, 3 for feet.
     */
    val extraPlaces: Int by lazy {
        val exponent = decimalExponent(millimetres)
        if (millimetres == Rational.of(BigInt.TEN.pow(exponent), BigInt.ONE)) exponent else exponent + 1
    }
}

/**
 * A unit angles are written in, and its size in radians, the model's unit of angle, exactly: [symbol] as it is typed,
 * [sign] as it is read after a number.
 */
enum class AngleUnit(val symbol: String, val radians: Real, val sign: String) {
    DEGREE("deg", Real.PI / Real.of(DEGREES_PER_HALF_TURN), "°"),
    RADIAN("rad", Real.ONE, " rad"),
}

private const val MM_PER_CM = 10L
private const val MM_PER_M = 1000L
private const val MM_PER_INCH_TIMES_FIVE = 127L
private const val FIVE = 5L
private const val INCHES_PER_FOOT = 12L
private const val DEGREES_PER_HALF_TURN = 180L
