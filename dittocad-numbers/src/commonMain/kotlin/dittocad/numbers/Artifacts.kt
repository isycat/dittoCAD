package dittocad.numbers

/**
 * The floating-point artifacts in [text], each as it appears there: exponent notation (`1.0E-7`), a run of four nines in
 * a fraction (`2.9999997`), a run of four zeros in a fraction after a significant digit (`0.30000000000000004`), a
 * negative zero, and the names doubles give infinities and undefined results. What the formatter writes has none of
 * them; this is the test every text a user can see passes.
 */
fun floatingPointArtifacts(text: String): List<String> = EXPONENT.findAll(text).map { it.value }.toList() +
    DECIMAL.findAll(text).map { it.value }.filter(::hasRun).toList() +
    NEGATIVE_ZERO.findAll(text).map { it.value }.toList() +
    SPECIAL.findAll(text).map { it.value }.toList()

private fun hasRun(decimal: String): Boolean {
    val whole = decimal.substringBefore('.')
    val fraction = decimal.substringAfter('.')
    val firstSignificant = if (whole.any { it != '0' }) 0 else fraction.indexOfFirst { it != '0' }.takeIf { it >= 0 } ?: fraction.length
    return RUN_OF_NINES in fraction || RUN_OF_ZEROS in fraction.substring(firstSignificant)
}

private val EXPONENT = Regex("""\d(?:\.\d*)?[eE][+-]?\d+""")
private val DECIMAL = Regex("""\d+\.\d+""")
private val NEGATIVE_ZERO = Regex("""(?<![\d.])-0(?:\.0+)?(?![\d.])""")
private val SPECIAL = Regex("""\bNaN\b|-?\bInfinity\b""")
private const val RUN_OF_NINES = "9999"
private const val RUN_OF_ZEROS = "0000"
