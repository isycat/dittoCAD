package dittocad.code

import kotlin.jvm.JvmInline

/**
 * An unsigned number exactly as written in decimal, as `0.1`, `25.4` or `1e-3`: the definition of a value, never a
 * binary approximation of it. [toDouble] is the approximation an evaluation caches beside it.
 */
@JvmInline
value class Decimal private constructor(val text: String) {
    fun toDouble(): Double = text.toDouble()

    override fun toString(): String = text

    companion object {
        private val WRITTEN = Regex("""\d+(\.\d+)?([eE][+-]?\d+)?""")

        val ZERO = Decimal("0")

        /** The decimal [text] writes, or null when it is not an unsigned decimal number. */
        fun of(text: String): Decimal? = if (WRITTEN.matches(text)) Decimal(text) else null

        fun of(whole: Long): Decimal {
            require(whole >= 0) { "a decimal is unsigned; $whole carries its sign apart" }
            return Decimal(whole.toString())
        }
    }
}
