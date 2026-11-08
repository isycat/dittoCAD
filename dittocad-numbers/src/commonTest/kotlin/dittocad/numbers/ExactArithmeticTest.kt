package dittocad.numbers

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The laws exact arithmetic keeps, on random values small and large, in every build (the JVM and Wasm alike). */
class ExactArithmeticTest {
    private val random = Random(11)

    private fun integer(): BigInt {
        val digits = random.nextInt(1, 60)
        val text = (1..digits).map { random.nextInt(10) }.joinToString("").trimStart('0').ifEmpty { "0" }
        return BigInt.parseOrNull(if (random.nextBoolean()) "-$text" else text)!!
    }

    /** Small values mostly, and values near and beyond 64 bits, so both forms and the moves between them are reached. */
    private fun rational(): Rational = when (random.nextInt(5)) {
        0 -> Rational.of(random.nextLong(-1000, 1000), random.nextLong(1, 1000))
        1 -> Rational.of(random.nextLong(), random.nextLong(1, Long.MAX_VALUE))
        2 -> Rational.of(random.nextLong(-1L shl 31, 1L shl 31), 1)
        3 -> Rational.of(integer(), integer().abs() + BigInt.ONE)
        else -> Rational.of(Long.MAX_VALUE - random.nextLong(0, 3), Long.MAX_VALUE - random.nextLong(0, 3))
    }

    @Test
    fun integerOperationsUndoEachOther() = repeat(2000) {
        val (a, b) = integer() to integer()
        assertEquals(a, a + b - b)
        assertEquals(a, BigInt.parseOrNull(a.toString()))
        if (!b.isZero) {
            assertEquals(a, a * b / b)
            val (quotient, remainder) = a.divRem(b)
            assertEquals(a, quotient * b + remainder)
            assertTrue(remainder.abs() < b.abs() && (remainder.isZero || remainder.signum == a.signum))
        }
        val bits = random.nextInt(0, 100)
        assertEquals(a * BigInt.of(2).pow(bits), a shl bits)
        val root = a.abs().isqrt()
        assertTrue(root * root <= a.abs() && (root + BigInt.ONE) * (root + BigInt.ONE) > a.abs())
    }

    @Test
    fun rationalsFormAField() = repeat(2000) {
        val (a, b, c) = Triple(rational(), rational(), rational())
        assertEquals(a + b, b + a)
        assertEquals(a * b, b * a)
        assertEquals((a + b) + c, a + (b + c))
        assertEquals((a * b) * c, a * (b * c))
        assertEquals(a * (b + c), a * b + a * c)
        assertEquals(a, a + Rational.ZERO)
        assertEquals(a, a * Rational.ONE)
        assertEquals(Rational.ZERO, a + -a)
        assertEquals(a, a - b + b)
        if (a.signum != 0) assertEquals(Rational.ONE, a * a.reciprocal())
        if (b.signum != 0) assertEquals(a, a / b * b)
    }

    @Test
    fun equalValuesHaveOneFormAndOneHash() = repeat(2000) {
        val (a, b) = rational() to rational()
        assertEquals((a - b).signum, a.compareTo(b).coerceIn(-1, 1))
        val k = Rational.of(random.nextLong(1, 1_000_000))
        val scaled = Rational.of(a.numerator * k.numerator, a.denominator * k.numerator)
        assertEquals(a, scaled)
        assertEquals(a.hashCode(), scaled.hashCode())
        assertEquals(a, Rational.parseOrNull(a.numerator.toString())!! / Rational.parseOrNull(a.denominator.toString())!!)
    }

    @Test
    fun decimalLiteralsReadExactly() {
        assertEquals(Rational.of(1, 10), Rational.parseOrNull("0.1"))
        assertEquals(Rational.of(25, 2), Rational.parseOrNull("12.50"))
        assertEquals(Rational.ZERO, Rational.parseOrNull("-0.000"))
        assertEquals(Rational.of(1000), Rational.parseOrNull("1e3"))
        assertEquals(Rational.of(-1, 400), Rational.parseOrNull("-2.5E-3"))
        assertEquals(Rational.of(3, 10), Rational.parseOrNull("0.1")!! + Rational.parseOrNull("0.2")!!)
        listOf("", ".", "-", "1.2.3", "e5", "1e", "0x10", "1,5").forEach { assertEquals(null, Rational.parseOrNull(it), it) }
    }

    @Test
    fun doublesConvertExactlyBothWays() = repeat(5000) {
        val value = Double.fromBits(random.nextLong()).takeIf { it.isFinite() } ?: return@repeat
        assertEquals(value, Rational.of(value).toDouble())
    }
}
