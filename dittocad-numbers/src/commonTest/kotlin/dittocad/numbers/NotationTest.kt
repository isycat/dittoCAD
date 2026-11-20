package dittocad.numbers

import kotlin.math.PI
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The one formatter: what users see for doubles, rationals and reals, in every unit and precision. */
class NotationTest {
    private val notation = Notation.DEFAULT

    @Test
    fun lengthsAreWrittenToFourPlacesWithoutArtifacts() {
        assertEquals("10 mm", notation.length(10.0))
        assertEquals("2.5 mm", notation.length(2.5))
        assertEquals("0.3 mm", notation.length(0.1 + 0.2))
        assertEquals("3 mm", notation.length(2.9999999999997))
        assertEquals("-12.3457 mm", notation.length(-12.34567))
        assertEquals("1234567.891 mm", notation.length(1234567.891))
        assertEquals("100000000000000000000 mm", notation.length(1e20))
    }

    @Test
    fun smallValuesKeepThreeSignificantDigitsDownToTheNinthPlace() {
        assertEquals("0.0000001 mm", notation.length(1e-7))
        assertEquals("-0.0001 mm", notation.length(-0.0001))
        assertEquals("0.0123 mm", notation.length(0.012345))
        assertEquals("0 mm", notation.length(-1e-10))
        assertEquals("0 mm", notation.length(0.1 + 0.2 - 0.3))
    }

    @Test
    fun areasVolumesAndAnglesHaveTheirUnits() {
        assertEquals("2286.9026 mm²", notation.area(2286.90265))
        assertEquals("24000 mm³", notation.volume(24000.0))
        assertEquals("30°", notation.angle(PI / 6))
        assertEquals("30°", notation.angle(Real.PI / Real.of(6)))
        assertEquals("57.2958°", notation.angle(1.0))
        assertEquals("30 deg", notation.copy(forTyping = true).angle(PI / 6), "as typed and kept")
        assertEquals("1 rad", Notation(angleUnit = AngleUnit.RADIAN).angle(1.0))
    }

    @Test
    fun otherUnitsConvertExactly() {
        val inches = Notation(lengthUnit = LengthUnit.INCH)
        assertEquals("1 in", inches.length(25.4))
        assertEquals("3 in", inches.length(76.2))
        // To six places in inches, as finely as four in millimetres: never coarser than a tenth of a micrometre.
        assertEquals("0.03937 in", inches.length(1.0))
        assertEquals("1 in²", inches.area(645.16))
        assertEquals("1 ft", Notation(lengthUnit = LengthUnit.FOOT).length(304.8))
        assertEquals("0.25 m", Notation(lengthUnit = LengthUnit.METRE).length(250.0))
    }

    @Test
    fun roundingIsFromTheExactValueWithHalvesAwayFromZero() {
        val whole = Notation(precision = Precision(decimals = 0, significant = 1, finest = 0))
        assertEquals(listOf("3", "-3", "1", "2", "0"), listOf(2.5, -2.5, 0.5, 1.5, 0.49999999999999994).map(whole::number))
        val tenths = Notation(precision = Precision(decimals = 1, significant = 1, finest = 1))
        assertEquals("0.3", tenths.number(0.25))
        // The double written 0.35 is 0.34999999999999997779…: it rounds down.
        assertEquals("0.3", tenths.number(0.35))
        assertEquals("0.4", tenths.number(Rational.parseOrNull("0.35")!!.let(Real::of)))
    }

    @Test
    fun realsAreRoundedFromCertifiedEnclosures() {
        assertEquals("1.4142", notation.number(Real.of(2).sqrt()))
        assertEquals("314.1593 mm", notation.length(Real.PI * Real.of(100)))
        assertEquals("0.3183", notation.number(Real.ONE / Real.PI))
        assertEquals("0.4142", notation.number(Real.ONE / (Real.ONE + Real.of(2).sqrt())))
        assertEquals("1.5", notation.number(Real.of(Rational.of(3, 2))))
    }

    @Test
    fun typedValuesComeBackAsTyped() {
        val typed = Notation.TYPED
        assertEquals("0.1 mm", typed.length(0.1))
        assertEquals("1.23456789012345", typed.number(1.23456789012345))
        assertEquals("0.3", typed.number(0.1 + 0.2))
        assertEquals("0.00000000000000000001", typed.number(1e-20))
        assertEquals("123456789.125", typed.number(123456789.125))
        val random = Random(5)
        repeat(2000) {
            val digits = random.nextLong(10, 1_000_000_000_000_000L).toString().take(15)
            val point = random.nextInt(1, digits.length)
            val text = digits.substring(0, point) + "." + digits.substring(point)
            val expected = Notation(precision = Precision(0, 30, 30)).number(Real.of(Rational.parseOrNull(text)!!))
            assertEquals(expected, typed.number(text.toDouble()), "typed $text")
        }
    }

    @Test
    fun everythingWrittenIsWithinHalfAUnitOfTheExactValueAndFreeOfArtifacts() {
        val random = Random(3)
        repeat(5000) {
            val value = when (random.nextInt(3)) {
                0 -> Double.fromBits(random.nextLong()).takeIf { it.isFinite() && kotlin.math.abs(it) < 1e30 } ?: 1.0
                1 -> random.nextDouble(-1e4, 1e4)
                else -> random.nextInt(-100_000, 100_000) / 1000.0
            }
            val precision = Precision(random.nextInt(0, 7), random.nextInt(1, 7), random.nextInt(9, 13))
            val written = Notation(precision = precision).number(value)
            assertEquals(emptyList(), floatingPointArtifacts(written), "$written for $value")
            val places = written.substringAfter('.', "").length
            val error = (Rational.parseOrNull(written)!! - Rational.of(value)).abs()
            assertTrue(error <= Rational.of(BigInt.ONE, BigInt.TEN.pow(places) * BigInt.of(2)), "$written is not $value rounded")
        }
    }
}
