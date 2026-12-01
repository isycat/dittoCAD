package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Vec3
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * What a B-spline curve reads once for its searches and divisions, its spread of points, their tree and its measured
 * samples, is let go when the document comes to rest but where kept, and read again, the same, when asked for: kept for
 * good, the RC buggy's curves held 50 MB of what it held at rest (2026-12-01). Counted in what is held, never timed.
 */
@Alone
class CurveReadForgottenJvmTest {
    private fun curve(lift: Double): BSplineCurve {
        val knots = List(DEGREE) { 0.0 } + List(SPANS + 1) { it.toDouble() } + List(DEGREE) { SPANS.toDouble() }
        val points = List(SPANS + DEGREE) { i -> Vec3(i.toDouble(), sin(i * 0.9), lift) }
        return BSplineCurve(DEGREE, knots, points)
    }

    @Test
    fun whatIsReadOfACurveIsLetGoButWhereKeptAndReadAgainTheSame() {
        val (gone, kept) = curve(0.0) to curve(5.0)
        val at = Vec3(2.5, 1.0, 0.5)
        val before = gone.parameter(at)
        kept.parameter(at)
        val keptRead = assertNotNull(kept.readKept, "read once")
        assertNotNull(gone.readKept, "read once")
        AtRest.forgetAllBut(setOf(keptRead))
        assertNull(gone.readKept, "what nothing keeps is let go")
        assertSame(keptRead, kept.readKept, "what is kept stays as read")
        assertEquals(before, gone.parameter(at), "read again, the same")
        AtRest.forgetAllBut(emptySet<Forgettable>())
        assertNull(gone.readKept, "read again and let go again")
        assertNull(kept.readKept, "let go once no longer kept")
    }

    private companion object {
        const val DEGREE = 3
        const val SPANS = 6
    }
}
