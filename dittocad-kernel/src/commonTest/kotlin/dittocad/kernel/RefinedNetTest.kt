package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.DisplacingWork
import dittocad.kernel.geometry.refined
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A surface made finer has a knot more at each parameter asked, each way, and is the same surface: its points are
 * where they were at every parameter. Unweighted, a knot put in remakes only the rows of control points of the piece
 * it is put in, and the surface is made once: a side carried along a file's face put tens of knots into a net of
 * hundreds of rows each move, remaking every row and making a surface for each knot.
 */
class RefinedNetTest {
    private val wavy = BSplineSurface(
        DEGREE,
        DEGREE,
        clamped(ROWS),
        clamped(COLUMNS),
        (0 until ROWS).map { i -> (0 until COLUMNS).map { j -> Vec3(i.toDouble(), j.toDouble(), sin(i * 0.3) * sin(j * 0.7)) } },
    )

    @Test
    fun aFinerNetIsTheSameSurfaceAndRemakesOnlyTheRowsEachKnotParts() {
        val alongU = (1..KNOTS).map { it * (ROWS - DEGREE) / (KNOTS + 1.0) + 0.37 }
        val alongV = listOf(0.5, 1.5)
        val before = DisplacingWork.surfacePoints
        val finer = wavy.refined(alongU, alongV)
        val remade = DisplacingWork.surfacePoints - before
        assertEquals(wavy.knotsU.size + KNOTS, finer.knotsU.size)
        assertEquals(wavy.knotsV.size + alongV.size, finer.knotsV.size)
        assertEquals(ROWS + KNOTS, finer.net.size)
        val off = (0..SAMPLES).maxOf { k ->
            val at = Vec2((ROWS - DEGREE) * k / SAMPLES.toDouble(), (COLUMNS - DEGREE) * ((k * 7) % SAMPLES) / SAMPLES.toDouble())
            finer.point(at).distanceTo(wavy.point(at))
        }
        assertTrue(off <= SAME, "the finer surface lies off the surface by $off")
        val most = KNOTS * DEGREE * COLUMNS + alongV.size * DEGREE * (ROWS + KNOTS)
        assertTrue(remade <= most, "control points remade: $remade, at most $most")
    }

    private fun clamped(count: Int): List<Double> =
        List(DEGREE + 1) { 0.0 } + (1 until count - DEGREE).map { it.toDouble() } + List(DEGREE + 1) { (count - DEGREE).toDouble() }

    private companion object {
        const val DEGREE = 3
        const val ROWS = 400
        const val COLUMNS = 6
        const val KNOTS = 30
        const val SAMPLES = 199
        const val SAME = 1e-9
    }
}
