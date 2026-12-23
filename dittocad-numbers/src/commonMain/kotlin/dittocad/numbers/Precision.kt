package dittocad.numbers

/**
 * The digits numbers are shown with: [decimals] places after the point, or more for a small value, enough to keep
 * [significant] significant digits, but never more than [finest] places. Trailing zeros are dropped. Where
 * [ofMillimetres], the places are a millimetre's: a length in a larger unit gets as many more as it takes to say as
 * much, so a precision to the micrometre stays one in inches.
 */
data class Precision(val decimals: Int, val significant: Int, val finest: Int, val ofMillimetres: Boolean = false) {
    init {
        require(decimals in 0..finest && significant >= 1) { "a precision needs 0 ≤ decimals ≤ finest and a significant digit" }
    }

    /** The places a value of decimal magnitude [exponent] (10^exponent ≤ |value| < 10^(exponent + 1)) is written to. */
    internal fun placesFor(exponent: Int): Int = minOf(finest, maxOf(decimals, significant - 1 - exponent))

    /** This precision for lengths in [unit]: where its places are a millimetre's, as many more as the unit needs. */
    fun forLength(unit: LengthUnit): Precision {
        val more = if (ofMillimetres) unit.extraPlaces else 0
        return if (more == 0) this else copy(decimals = decimals + more, finest = finest + more)
    }

    companion object {
        /**
         * Sizes on the model and in messages: to four places in millimetres, which say a thou (0.0254 mm) exactly, small
         * values to three significant digits.
         */
        val DEFAULT = Precision(decimals = 4, significant = 3, finest = 9, ofMillimetres = true)

        /**
         * A value someone typed, back as they typed it: 15 significant digits, the most a decimal keeps through a double,
         * so every decimal of up to 15 digits returns unchanged. Enough places for the smallest double.
         */
        val TYPED = Precision(decimals = 0, significant = DOUBLE_DIGITS, finest = DOUBLE_PLACES)

        /** A place on the model as it is kept: always to the finest place a size is shown to, finer than two points are told apart. */
        val PLACE = DEFAULT.copy(decimals = DEFAULT.finest, ofMillimetres = false)
    }
}

/** Significant decimal digits that survive a round trip through a double. */
internal const val DOUBLE_DIGITS = 15

/** Places that hold 15 significant digits of the smallest positive double, 4.9·10^-324. */
private const val DOUBLE_PLACES = 340
