package dittocad.numbers

/** π^[piPower]·√[radicand], with the radicand a square-free positive integer: one of the numbers a symbolic real combines. */
internal data class Radical(val piPower: Int, val radicand: Long) : Comparable<Radical> {
    override fun compareTo(other: Radical): Int = compareValuesBy(this, other, Radical::piPower, Radical::radicand)

    companion object {
        val ONE = Radical(0, 1)
    }
}

/** A symbolic real: the coefficient of each radical it combines, none of them zero. */
internal typealias Terms = Map<Radical, Rational>

internal fun sumOf(a: Terms, b: Terms): Terms = (a.keys + b.keys).mapNotNull { radical ->
    ((a[radical] ?: Rational.ZERO) + (b[radical] ?: Rational.ZERO)).takeIf { it.signum != 0 }?.let { radical to it }
}.toMap()

/** The product of two symbolic reals, or null where a radicand would not fit in 64 bits. */
internal fun productOf(a: Terms, b: Terms): Terms? {
    val products = a.flatMap { (x, xCoefficient) ->
        b.map { (y, yCoefficient) ->
            val (radical, factor) = product(x, y) ?: return null
            radical to xCoefficient * yCoefficient * factor
        }
    }
    return products.groupBy({ it.first }, { it.second })
        .mapValues { (_, coefficients) -> coefficients.reduce(Rational::plus) }
        .filterValues { it.signum != 0 }
}

/** 1 / (c·π^k·√r) = 1/(c·r) · π^−k·√r. */
internal fun inverseOf(radical: Radical, coefficient: Rational): Terms =
    mapOf(Radical(-radical.piPower, radical.radicand) to (coefficient * Rational.of(radical.radicand)).reciprocal())

/** π^j·√a · π^k·√b = g · π^(j+k)·√((a/g)·(b/g)) with g = gcd(a, b): square-free a and b leave a square-free product. */
private fun product(x: Radical, y: Radical): Pair<Radical, Rational>? {
    val g = gcd(x.radicand, y.radicand)
    val (a, b) = x.radicand / g to y.radicand / g
    return if (productFits(a, b)) Radical(x.piPower + y.piPower, a * b) to Rational.of(g) else null
}

/** How the symbolic value evaluates: a sum of rational multiples of π's powers and square roots. */
internal fun nodeOf(terms: Terms): Constructive =
    terms.entries.map { (radical, coefficient) -> termNode(radical, coefficient) }.reduceOrNull<Constructive, Constructive>(::SumNode)
        ?: ExactNode(Rational.ZERO)

private fun termNode(radical: Radical, coefficient: Rational): Constructive {
    val factors = listOfNotNull(
        piPowerNode(radical.piPower),
        SquareRootNode(ExactNode(Rational.of(radical.radicand))).takeIf { radical.radicand != 1L },
    )
    return when {
        factors.isEmpty() -> ExactNode(coefficient)
        coefficient == Rational.ONE -> factors.reduce(::ProductNode)
        else -> (listOf(ExactNode(coefficient)) + factors).reduce(::ProductNode)
    }
}

/** π^n; a negative power is the reciprocal of the positive one, which exceeds 2^n since π exceeds 2. */
private fun piPowerNode(power: Int): Constructive? = when {
    power == 0 -> null
    power > 0 -> List<Constructive>(power) { PiNode }.reduce(::ProductNode)
    else -> ReciprocalNode(List<Constructive>(-power) { PiNode }.reduce(::ProductNode), -power)
}

/** The exact value written out: each term as its coefficient times π's power and the square root, as `3/2·π·√2`. */
internal fun textOf(terms: Terms): String = if (terms.isEmpty()) {
    "0"
} else {
    terms.entries.sortedBy { it.key }.mapIndexed { index, (radical, coefficient) ->
        val factors = listOfNotNull(
            when (radical.piPower) {
                0 -> null
                1 -> "π"
                else -> "π^${radical.piPower}"
            },
            "√${radical.radicand}".takeIf { radical.radicand != 1L },
        )
        val magnitude = coefficient.abs()
        val written = (if (magnitude == Rational.ONE && factors.isNotEmpty()) factors else listOf("$magnitude") + factors).joinToString("·")
        when {
            index == 0 && coefficient.signum < 0 -> "-$written"
            index == 0 -> written
            coefficient.signum < 0 -> " - $written"
            else -> " + $written"
        }
    }.joinToString("")
}
