package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BorderFitTest {
    private val file = Tolerance(linear = 1e-3)
    private val plane = Plane(Frame.WORLD)
    private val near = Aabb(Vec3.ZERO, Vec3(0.75, 1.0, file.linear))

    private fun sheet(peak: Double, extra: Int = 0): BSplineSurface {
        val ends = (0..(extra + 1)).map(Int::toDouble)
        val knots = listOf(0.0) + ends.flatMap { listOf(it, it) } + ends.last()
        val net = (0..(2 * (extra + 1))).map { i ->
            (0..2).map { j ->
                val height = if (i == 1 && j == 1) 4 * peak else 0.0
                Vec3(i / 2.0, j / 2.0, height)
            }
        }
        return BSplineSurface(2, 2, knots, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), net)
    }

    @Test
    fun onlyTheRimRunsPastThePatch() {
        val rise = file.linear * 0.75
        val patch = sheet(rise)
        assertTrue(patch.liesOn(plane, file, 0.1))
        assertFalse(sheet(2 * rise).liesOn(plane, file, 0.1))
        assertFalse(patch.liesOn(plane, file, 1.0))
    }

    @Test
    fun aTiltedRimMustAlsoHaveRoomToRise() {
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val net = listOf(0.0, 1.0).map { x ->
            listOf(0.0, 1.0).map { y -> Vec3(x, y, file.linear * (0.8 - 0.4 * x)) }
        }
        val sheet = BSplineSurface(1, 1, knots, knots, net)
        assertTrue(sheet.liesOn(plane, file))
        assertFalse(sheet.liesOn(plane, file, 1.0))
    }

    @Test
    fun unrelatedSpansDoNotAddBorderChecks() {
        fun checks(extra: Int): Long {
            val patch = sheet(file.linear * 0.75, extra)
            val before = SplineQuadricWork.borders
            assertTrue(patch.liesOn(plane, file, 0.1, near))
            return SplineQuadricWork.borders - before
        }
        val count = checks(10)
        assertTrue(count > 0)
        assertEquals(count, checks(1000))
    }
}
