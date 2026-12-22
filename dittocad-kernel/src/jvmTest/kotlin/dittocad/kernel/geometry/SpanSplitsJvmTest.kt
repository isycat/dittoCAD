package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@Alone
class SpanSplitsJvmTest {
    private val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
    private val controls = listOf(-1.0, 0.0, 1.0)
    private val net = controls.map { x -> controls.map { y -> Vec3(x, y, if (y == 0.0) -1.0 else 1.0) } }
    private val sheet = BSplineSurface(2, 2, knots, knots, net)

    @Test
    fun onlyOneCrossingKeepsItsSubdivisionsBetweenSteps() {
        val splits = SplineQuadricBends.splits.get()
        forgetLately()
        val empty = retainedBytes(splits)
        val short = retainedAfter(10)
        assertTrue(short > empty)
        assertEquals(short, retainedAfter(1000))
        forgetLately()
        assertEquals(0, retainedOf(splits, "CrossingPiece"))
    }

    private fun retainedAfter(inputs: Int): Long {
        val splits = SplineQuadricBends.splits.get()
        val crossings = List(inputs) { i ->
            val plane = Plane(Frame(Vec3.Y * i.toDouble(), Vec3.Y, Vec3.Z))
            val crossing = assertNotNull(SplineQuadricBends.of(sheet, plane))
            val bound = crossing.bend(Vec3.ZERO, Vec3.ZERO, 0.5, 0.0)
            assertTrue(bound.isFinite() && bound >= 2.0, "the section z = y² bends by two at the origin, bound $bound")
            crossing
        }
        assertTrue(retainedOf(splits, "CrossingPiece") > 0)
        assertEquals(inputs, retainedOf(crossings, "CrossingPiece"))
        val held = retainedBytes(splits)
        crossings.first().letGoOfHalves()
        assertEquals(held, retainedBytes(splits))
        crossings.last().letGoOfHalves()
        assertEquals(0, retainedOf(splits, "CrossingPiece"))
        crossings.last().bend(Vec3.ZERO, Vec3.ZERO, 0.5, 0.0)
        return held
    }
}
