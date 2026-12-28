package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.MovedSeedWork
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.OnSheets
import dittocad.kernel.geometry.crossingSine
import dittocad.kernel.geometry.sharpestOrAlong
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ChordNormalsTest {
    private val radius = 4.5
    private val bore = 3.5
    private val axis = Vec3(0.0, 0.0, 3.2)

    private fun crossing(spans: Int): Meeting {
        val ends = (0..spans).map(Int::toDouble)
        val along = listOf(ends.first()) + ends + ends.last()
        val around = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val net = ends.map { z -> listOf(Vec3(4.0, 0.0, z), Vec3(4.0, 4.0, z), Vec3(0.0, 4.0, z)) }
        val weights = ends.map { listOf(1.0, sqrt(0.5), 1.0) }
        val wall = OffsetSurface(BSplineSurface(1, 2, along, around, net, weights), 4.0 - radius)
        return Meeting(wall, Cylinder(Frame.fromZ(axis, Vec3.X), bore))
    }

    private fun point(t: Double): Vec3 {
        val y = radius * sin(t)
        return Vec3(radius * cos(t), y, sqrt(bore * bore - y * y))
    }

    private fun curvature(t: Double): Double {
        val (x, y, z) = point(t)
        val velocity = Vec3(-y, x, -x * y / z)
        val acceleration = Vec3(-x, -y, (y * y - x * x - velocity.z * velocity.z) / z)
        return (velocity cross acceleration).length / (velocity.length * velocity.length * velocity.length)
    }

    @Test
    fun aChordNeedsOnlyTheNormalsAtItsEnds() {
        for (spans in listOf(10, 1000)) {
            val crossing = crossing(spans)
            val a = OnSheets(axis + point(0.3))
            val b = OnSheets(axis + point(0.31))
            crossing.crossingSine(a)
            crossing.crossingSine(b)
            val before = MovedSeedWork.piecesRead
            val bound = assertNotNull(crossing.sharpestOrAlong(a, b) { null })
            assertEquals(bound, crossing.sharpestOrAlong(b, a) { null })
            assertEquals(0L, MovedSeedWork.piecesRead - before)
            for (t in listOf(0.3, 0.305, 0.31)) assertTrue(curvature(t) <= bound)
        }
    }
}
