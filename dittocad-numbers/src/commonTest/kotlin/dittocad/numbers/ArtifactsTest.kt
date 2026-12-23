package dittocad.numbers

import kotlin.test.Test
import kotlin.test.assertEquals

/** The check every text a user can see passes: what counts as a floating-point artifact and what does not. */
class ArtifactsTest {
    @Test
    fun artifactsAreFound() = listOf(
        "move by more than 1.0E-7 mm" to "1.0E-7",
        "a gap of 1e-9" to "1e-9",
        "x.9999997659 long" to "2.9999997659",
        "0.30000000000000004 mm" to "0.30000000000000004",
        "2.50000001 mm" to "2.50000001",
        "12.0000 mm" to "12.0000",
        "-0 mm" to "-0",
        "-0.000" to "-0.000",
        "NaN" to "NaN",
        "-Infinity mm" to "-Infinity",
    ).forEach { (text, artifact) ->
        val found = floatingPointArtifacts(text.replace("x.", "2."))
        assertEquals(listOf(artifact), found, text)
    }

    @Test
    fun cleanNumbersPass() = listOf(
        "0.0000001 mm",
        "1000 mm",
        "2286.903 mm²",
        "R 5 mm",
        "Ø 12 mm",
        "F1.top~[F3.side0]#0",
        "9999 mm",
        "10.05 mm",
        "-0.5 mm",
        "3.1416 ± 0.01",
        "use a radius of at most 14.999 mm",
    ).forEach { assertEquals(emptyList(), floatingPointArtifacts(it), it) }

    @Test
    fun aDoublesRoundingIsWrittenAsTheDecimalItStandsFor() = listOf(
        "19.999999999999996 mm" to "20 mm",
        "0.30000000000000004 mm" to "0.3 mm",
        "-7.000000000000001 mm" to "-7 mm",
        "width / 3 + 30.000000000001435 mm" to "width / 3 + 30 mm",
        "34.64101615137755 mm" to "34.64101615137755 mm",
        "3.141592653589793" to "3.141592653589793",
        "1.00001 mm" to "1.00001 mm",
        "0.00001 mm" to "0.00001 mm",
    ).forEach { (kept, read) -> assertEquals(read, withoutFloatNoise(kept), kept) }
}
