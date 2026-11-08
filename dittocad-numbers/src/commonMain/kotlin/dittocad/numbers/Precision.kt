package dittocad.numbers

/**
 * The digits numbers are shown with: [decimals] places after the point, or more for a small value, enough to keep
 * [significant] significant digits, but never more than [finest] places. Trailing zeros are dropped.
 */
data class Precision(val decimals: Int, val significant: Int, val finest: Int) {
    init {
        require(decimals in 0..finest && significant >= 1) { "a precision needs 0 ≤ decimals ≤ finest and a significant digit" }
    }

    /** The places a value of decimal magnitude [exponent] (10^exponent ≤ |value| < 10^(exponent + 1)) is written to. */
    internal fun placesFor(exponent: Int): Int = minOf(finest, maxOf(decimals, significant - 1 - exponent))

    companion object {
        /** Sizes on the model and in messages: to the micrometre in millimetres, small values to three significant digits. */
        val DEFAULT = Precision(decimals = 3, significant = 3, finest = 9)

        /**
         * A value someone typed, back as they typed it: 15 significant digits, the most a decimal keeps through a double,
         * so every decimal of up to 15 digits returns unchanged. Enough places for the smallest double.
         */
        val TYPED = Precision(decimals = 0, significant = DOUBLE_DIGITS, finest = DOUBLE_PLACES)
    }
}

/** Significant decimal digits that survive a round trip through a double. */
private const val DOUBLE_DIGITS = 15

/** Places that hold 15 significant digits of the smallest positive double, 4.9·10^-324. */
private const val DOUBLE_PLACES = 340
