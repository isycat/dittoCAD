package dittocad.exchange.step

import dittocad.kernel.check.MassProperties
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A file from elsewhere reads as the part it describes: NIST's FTC-11 washer, in degrees and millimetres. */
class NistFileTest {
    /**
     * The washer's volume by Pappus, from its section: the rectangle from 16 to 31.5 mm below the plane z = 0, and above it
     * the two rounds of radius 1.5 about the circles of 17.5 and 30 mm, cut flat at z = 0.425.
     */
    private val washer: Double = run {
        val (round, flat) = 1.5 to 0.425
        val half = { z: Double -> sqrt(round * round - z * z) }
        val underHalf = { z: Double -> (z * half(z) + round * round * asin(z / round)) / 2 }
        val below = 1.5 * (31.5 * 31.5 - 16.0 * 16.0) / 2
        val belowFlat = (30.0 * 30.0 - 17.5 * 17.5) / 2 * flat + (30.0 + 17.5) * (underHalf(flat) - underHalf(0.0))
        val aboveFlat = 2 * (17.5 + 30.0) * (underHalf(round) - underHalf(flat))
        2 * PI * (below + belowFlat + aboveFlat)
    }

    @Test
    fun theWasherReadsAsAValidSolidOfItsVolume() {
        val solid = StepImport.read(NIST_FTC_11).single()
        assertEquals("Solid1", solid.name)
        assertEquals(emptyList(), solid.findings)
        assertEquals(6, solid.body.faces.size)
        val volume = MassProperties.of(solid.body).volume
        assertTrue(abs(volume - washer) <= 1e-12 * washer, "$volume mm³, by Pappus $washer mm³")
    }

    @Test
    fun theWasherWrittenAgainReadsTheSame() {
        val first = StepImport.read(NIST_FTC_11).single()
        val again = StepImport.read(StepExport.write("washer", listOf(StepSolid("washer", first.body)), "2026-11-10T00:00:00")).single()
        assertEquals(emptyList(), again.findings)
        assertEquals(first.body.faces.map { it.name }, again.body.faces.map { it.name })
        assertEquals(MassProperties.of(first.body).volume, MassProperties.of(again.body).volume)
    }

    @Test
    fun aFileWithoutSolidsSaysSo() {
        val bare = NIST_FTC_11.lines().filterNot { "MANIFOLD_SOLID_BREP" in it }.joinToString("\n")
        val failure = kotlin.test.assertFailsWith<StepException> { StepImport.read(bare) }
        assertEquals("the file holds no solid B-rep", failure.message)
    }
}
