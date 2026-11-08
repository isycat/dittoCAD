package dittocad.numbers

import java.math.BigInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** Every operation of [BigInt] against Java's own big integers, on random operands of up to 20 limbs and every sign. */
class BigIntAgainstBigIntegerTest {
    private val random = Random(20261108)

    private fun randomInteger(): BigInteger {
        val limbs = random.nextInt(0, 21)
        val bits = if (limbs == 0) random.nextInt(0, 64) else limbs * 32 - random.nextInt(0, 32)
        // Runs of ones and zeros reach the carries and corrections that uniform bits rarely do.
        val value = when (random.nextInt(4)) {
            0 -> BigInteger.ONE.shiftLeft(bits).subtract(BigInteger.ONE)
            1 -> BigInteger.ONE.shiftLeft(bits)
            else -> BigInteger(bits, java.util.Random(random.nextLong()))
        }
        return if (random.nextBoolean()) value.negate() else value
    }

    private fun BigInteger.mine(): BigInt = BigInt.parseOrNull(toString())!!

    private fun cases() = List(3000) { randomInteger() to randomInteger() }

    @Test
    fun decimalTextRoundTrips() = cases().forEach { (a, _) -> assertEquals(a.toString(), a.mine().toString()) }

    @Test
    fun sumsDifferencesAndProductsAgree() = cases().forEach { (a, b) ->
        assertEquals(a.add(b).toString(), (a.mine() + b.mine()).toString(), "$a + $b")
        assertEquals(a.subtract(b).toString(), (a.mine() - b.mine()).toString(), "$a - $b")
        assertEquals(a.multiply(b).toString(), (a.mine() * b.mine()).toString(), "$a * $b")
    }

    @Test
    fun quotientsAndRemaindersAgree() = cases().filter { it.second.signum() != 0 }.forEach { (a, b) ->
        val (quotient, remainder) = a.mine().divRem(b.mine())
        val expected = a.divideAndRemainder(b)
        assertEquals(expected[0].toString(), quotient.toString(), "$a / $b")
        assertEquals(expected[1].toString(), remainder.toString(), "$a % $b")
    }

    @Test
    fun shiftsAgree() = cases().forEach { (a, _) ->
        val bits = random.nextInt(0, 200)
        assertEquals(a.shiftLeft(bits).toString(), (a.mine() shl bits).toString(), "$a << $bits")
        assertEquals(a.shiftRight(bits).toString(), (a.mine() shr bits).toString(), "$a >> $bits")
    }

    @Test
    fun comparisonsGcdsAndPowersAgree() = cases().forEach { (a, b) ->
        assertEquals(a.compareTo(b).coerceIn(-1, 1), a.mine().compareTo(b.mine()).coerceIn(-1, 1), "$a <=> $b")
        assertEquals(a.gcd(b).toString(), a.mine().gcd(b.mine()).toString(), "gcd($a, $b)")
        assertEquals(a.abs().bitLength(), a.mine().bitLength, "bit length of $a")
        assertEquals(a.pow(3).toString(), a.mine().pow(3).toString(), "$a^3")
    }

    @Test
    fun squareRootsAgree() = cases().forEach { (a, _) ->
        assertEquals(a.abs().sqrt().toString(), a.abs().mine().isqrt().toString(), "isqrt(${a.abs()})")
    }

    @Test
    fun conversionsToLongAndDoubleAgree() = cases().forEach { (a, _) ->
        assertEquals(a.toDouble(), a.mine().toDouble(), "$a as a double")
        assertEquals(if (a.bitLength() < 64) a.toLong() else null, a.mine().toLongOrNull(), "$a as a long")
    }

    @Test
    fun theExtremesOfLongConvert() = listOf(Long.MIN_VALUE, Long.MAX_VALUE, -1L, 0L, 1L, Int.MIN_VALUE.toLong()).forEach {
        assertEquals(it.toString(), BigInt.of(it).toString())
        assertEquals(it, BigInt.of(it).toLongOrNull())
    }
}
