package dittocad.kernel

import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.touchNear
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A touch whose extreme is placed at an end of its span has no room either side of it to bracket the rate's sign change
 * in. The brackets then started at nothing and grew by nothing, and the search never ended: a shelled housing's body check
 * hung on a seam edge's spline whose extreme fell on its span's end.
 */
class TouchAtSpanEndTest {
    private val rising = OfNumber { t -> t - 1.0 }

    @Test
    fun anExtremeAtItsSpansStartIsWhereItWasFound() = assertEquals(1.0, touchNear(rising, 1.0, 1.0, 2.0))

    @Test
    fun anExtremeAtItsSpansEndIsWhereItWasFound() = assertEquals(2.0, touchNear(rising, 2.0, 1.0, 2.0))

    @Test
    fun anExtremeWithinItsSpanIsPlacedWhereTheRateChangesSign() = assertEquals(1.0, touchNear(rising, 1.0 + 1e-12, 0.5, 1.5), 1e-12)
}
