package dittocad.kernel

import dittocad.kernel.geometry.Harmonic
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The zeros of a harmonic of degree two, where they are simple and where slope and bend vanish with it. */
class HarmonicTest {
    /**
     * 4√2 (cos θ − sin θ) − 4 cos 2θ is the slope of the harmonic two fillets of one face give where a 4 mm one crosses
     * a 2 mm one: it has a zero of order three at an eighth of a turn, where its slope and bend are zero too, and a
     * simple one at five eighths. Isolating them once took minutes, the spans beside the triple zero halved down to the
     * square of their distance from it.
     */
    @Test
    fun aZeroOfOrderThreeIsFoundAsOneZeroBesideASimpleOne() {
        val harmonic = Harmonic(0.0, 4 * sqrt(2.0), -4 * sqrt(2.0), -4.0, 0.0)
        val zeros = harmonic.zeros()
        assertEquals(2, zeros.size, "zeros: $zeros")
        assertTrue(abs(zeros[0].at - PI / 4) <= 1e-4 && zeros[0].double, "the triple zero: ${zeros[0]}")
        assertTrue(abs(zeros[1].at - 5 * PI / 4) <= 1e-9 && !zeros[1].double, "the simple zero: ${zeros[1]}")
    }

    @Test
    fun aHarmonicThatDoesNotVaryHasNoZeroToIsolate() {
        assertEquals(emptyList(), Harmonic(0.0).zeros())
        assertEquals(emptyList(), Harmonic(3.0).zeros())
    }

    @Test
    fun simpleZerosAreFoundWhereTheHarmonicCrosses() {
        // cos θ − 1/2 crosses at a sixth and five sixths of a turn.
        val zeros = Harmonic(-0.5, 1.0).zeros().map { it.at }
        assertEquals(2, zeros.size)
        assertTrue(abs(zeros[0] - PI / 3) <= 1e-9 && abs(zeros[1] - 5 * PI / 3) <= 1e-9, "zeros: $zeros")
    }
}
