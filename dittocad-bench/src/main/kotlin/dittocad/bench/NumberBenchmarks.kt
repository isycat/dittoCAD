package dittocad.bench

import dittocad.numbers.AngleUnit
import dittocad.numbers.BigInt
import dittocad.numbers.LengthUnit
import dittocad.numbers.Notation
import dittocad.numbers.Precision
import dittocad.numbers.Rational
import dittocad.numbers.Real
import java.math.BigInteger
import kotlin.random.Random

/** Results are folded in here, so no measured work can be optimised away. */
private var sink = 0L

private fun consume(value: Any) {
    sink += value.hashCode()
}

/**
 * Exact numbers against doubles, each pair doing the same work on the same values: decimal values as users type them
 * (thousandths of a millimetre), the arithmetic parameters and placements need, values that outgrow 64 bits, exact
 * reals, and writing numbers for people.
 */
internal fun numberTimings(): List<Timing> {
    val random = Random(2026)
    val thousandths = List(OPERATIONS) { random.nextLong(-100_000, 100_000) }
    val doubles = thousandths.map { it / 1000.0 }
    val rationals = thousandths.map { Rational.of(it, 1000) }
    val doubleGroups = doubles.chunked(4)
    val rationalGroups = rationals.chunked(4)
    val doublePairs = doubles.chunked(3).chunked(2)
    val rationalPairs = rationals.chunked(3).chunked(2)
    val half = Rational.of(1, 2)
    val angles = thousandths.take(WRITES).map { it / 10_000.0 }
    return listOf(
        time("sum $OPERATIONS decimal lengths: double") { consume(doubles.sum()) },
        time("sum $OPERATIONS decimal lengths: exact rational") { consume(rationals.fold(Rational.ZERO, Rational::plus)) },
        time("${OPERATIONS / 4} expressions (a + b / 2) · c - d: double") {
            consume(doubleGroups.sumOf { (a, b, c, d) -> (a + b / 2) * c - d })
        },
        time("${OPERATIONS / 4} expressions (a + b / 2) · c - d: exact rational") {
            consume(rationalGroups.fold(Rational.ZERO) { sum, (a, b, c, d) -> sum + ((a + b * half) * c - d) })
        },
        time("${OPERATIONS / 6} dot products of 3-vectors: double") {
            consume(doublePairs.sumOf { (u, v) -> u[0] * v[0] + u[1] * v[1] + u[2] * v[2] })
        },
        time("${OPERATIONS / 6} dot products of 3-vectors: exact rational") {
            consume(rationalPairs.fold(Rational.ZERO) { sum, (u, v) -> sum + (u[0] * v[0] + u[1] * v[1] + u[2] * v[2]) })
        },
        time("harmonic sum 1 + 1/2 + ... + 1/$HARMONIC: double") { consume((1..HARMONIC).sumOf { 1.0 / it }) },
        time("harmonic sum 1 + 1/2 + ... + 1/$HARMONIC: exact rational, past 64 bits") {
            consume((1..HARMONIC).fold(Rational.ZERO) { sum, k -> sum + Rational.of(1, k.toLong()) })
        },
    ) + bigIntegerTimings(random) + realTimings() + writingTimings(doubles.take(WRITES), angles)
}

/** dittoCAD's big integer against Java's own, which has decades of tuning and intrinsics behind it. */
private fun bigIntegerTimings(random: Random): List<Timing> {
    val integer = { BigInteger(BIG_BITS, java.util.Random(random.nextLong())) }
    val pairs = List(BIG_CASES) { integer() to integer() }
    val mine = pairs.map { (a, b) -> BigInt.parseOrNull(a.toString())!! to BigInt.parseOrNull(b.toString())!! }
    return listOf(
        time("$BIG_CASES products of $BIG_BITS-bit integers: java.math.BigInteger") { pairs.forEach { (a, b) -> consume(a.multiply(b)) } },
        time("$BIG_CASES products of $BIG_BITS-bit integers: BigInt") { mine.forEach { (a, b) -> consume(a * b) } },
        time("$BIG_CASES quotients of ${2 * BIG_BITS} by $BIG_BITS bits: java.math.BigInteger") {
            pairs.forEach { (a, b) -> consume(a.multiply(a).divide(b.add(BigInteger.ONE))) }
        },
        time("$BIG_CASES quotients of ${2 * BIG_BITS} by $BIG_BITS bits: BigInt") {
            mine.forEach { (a, b) -> consume((a * a) / (b + BigInt.ONE)) }
        },
    )
}

/** Exact reals: evaluation to many digits, a symbolic decision, and the worst case, an equality evaluation cannot settle. */
private fun realTimings(): List<Timing> {
    val thousandDigits = Notation(precision = Precision(DIGITS, 1, DIGITS))
    return listOf(
        time("√2 + √3 to $DIGITS decimal places, evaluated afresh", warmups = 3, runs = 10) {
            consume(thousandDigits.number(Real.of(2).sqrt() + Real.of(3).sqrt()))
        },
        time("1000 decisions √2 · √3 = √6, symbolic") {
            repeat(DECISIONS) { consume((Real.of(2).sqrt() * Real.of(3).sqrt()).compare(Real.of(6).sqrt())) }
        },
        time("√2 + √3 against √(5 + 2√6) to 2^-3000: undecided, reported", warmups = 3, runs = 10) {
            val nested = (Real.of(5) + Real.of(2) * Real.of(6).sqrt()).sqrt()
            consume((Real.of(2).sqrt() + Real.of(3).sqrt()).compare(nested))
        },
    )
}

/** Writing numbers for people: the one formatter, against the platform's shortest text for a double, artifacts and all. */
private fun writingTimings(lengths: List<Double>, angles: List<Double>): List<Timing> {
    val inches = Notation(lengthUnit = LengthUnit.INCH)
    val degrees = Notation(angleUnit = AngleUnit.DEGREE)
    return listOf(
        time("$WRITES lengths as text: Double.toString") { lengths.forEach { consume(it.toString()) } },
        time("$WRITES lengths in mm to the micrometre: the formatter") { lengths.forEach { consume(Notation.DEFAULT.length(it)) } },
        time("$WRITES lengths in inches: the formatter, exactly") { lengths.forEach { consume(inches.length(it)) } },
        time("$WRITES angles in degrees: the formatter, certified", warmups = 3, runs = 10) {
            angles.forEach { consume(degrees.angle(it)) }
        },
    )
}

private const val OPERATIONS = 120_000
private const val HARMONIC = 300
private const val BIG_CASES = 1000
private const val BIG_BITS = 2048
private const val DIGITS = 1000
private const val DECISIONS = 1000
private const val WRITES = 10_000
