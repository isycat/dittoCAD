package dittocad.kernel

import dittocad.kernel.construct.SplineSweep
import dittocad.kernel.construct.SweepCover
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SweepCoverTest {
    private val fit = Tolerance.DEFAULT
    private val turn = Transform.rotation(Vec3.Z, PI / 4)
    private val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)

    private fun sweep(height: Double, reverse: Boolean = false): SplineSweep {
        val net = listOf(-5.0, 0.0, 5.0).map { x ->
            listOf(-3.0, 0.0, 3.0).map { y ->
                turn.point(Vec3(x, y, if (x == 0.0 && y == 0.0) height else 0.0))
            }
        }
        val floor = BSplineSurface(2, 2, knots, knots, if (reverse) net.reversed() else net)
        return SplineSweep(floor, Vec3.Z * 4.0, !reverse, "wall")
    }

    @Test
    fun onlyFacesNearTheSlantedSidesNeedTheirSpanChecked() {
        val tool = box(8.0, 0.5, 1.0, Vec3(-4.0, 2.0, 1.0)).transformed(turn)
        val forward = sweep(0.0)
        val reversed = sweep(0.0, reverse = true)
        val solid = forward.body()
        assertTrue(tool.vertices.all { solid.locate(it.position, fit) == Containment.INSIDE })
        val reads = listOf(10, 1000).map { count ->
            val middle = List(count) { i -> box(0.5, 0.5, 1.0 / count, Vec3(0.0, 0.0, 1.0 + 2.0 * i / count), "mid$i") }
            val cover = SweepCover(Body(tool.faces + middle.flatMap { it.faces }), fit)
            assertTrue(cover.holds(forward))
            assertTrue(cover.holds(reversed))
            cover.facesRead
        }
        assertTrue(reads.first() > 0)
        assertEquals(reads.first(), reads.last())
    }

    @Test
    fun theFloorMayRiseThroughTheMiddleDespiteAllCornersBeingInside() {
        val bent = sweep(8.0)
        val solid = bent.body()
        val tool = box(8.0, 4.0, 1.0, Vec3(-4.0, -2.0, 1.0)).transformed(turn)
        assertTrue(tool.vertices.all { solid.locate(it.position, fit) == Containment.INSIDE })
        assertEquals(Containment.OUTSIDE, solid.locate(Vec3.Z * 1.5, fit))
        assertFalse(SweepCover(tool, fit).holds(bent))
    }
}
