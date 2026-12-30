package dittocad.kernel

import dittocad.kernel.boolean.reachApart
import dittocad.kernel.construct.straightEdge
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OffsetRulingTest {
    private val fit = Tolerance.DEFAULT

    private class Counted(override val size: Int) : AbstractList<List<Vec3>>() {
        var reads = 0
            private set

        override fun get(index: Int): List<Vec3> {
            reads++
            val point = Vec3.Y * (index.toDouble() / (size - 1) - 1.0)
            return listOf(point, point + Vec3.Z)
        }
    }

    private fun strip(low: Edge, high: Edge): Loop = Loop(
        listOf(
            Coedge(low, true),
            Coedge(straightEdge(low.endVertex, high.endVertex), true),
            Coedge(high, false),
            Coedge(straightEdge(high.startVertex, low.startVertex), true),
        ),
    )

    private fun arc(z: Vec3) = Edge(
        Circle(Frame.WORLD.copy(origin = z), 1.0),
        0.0,
        PI / 2,
        Vertex(z + Vec3.X),
        Vertex(z + Vec3.Y),
    )

    private val tube = Face(Cylinder(Frame.WORLD, 1.0), true, listOf(strip(arc(Vec3.ZERO), arc(Vec3.Z))), FaceName("tube"))

    private fun wall(net: List<List<Vec3>>, distance: Double): Face {
        val knots = listOf(0.0) + net.indices.map { it.toDouble() / net.lastIndex } + 1.0
        val surface = OffsetSurface(BSplineSurface(1, 1, knots, listOf(0.0, 0.0, 1.0, 1.0), net), distance)
        fun edge(i: Int) = straightEdge(Vertex(net.first()[i] + Vec3.X * distance), Vertex(net.last()[i] + Vec3.X * distance))
        return Face(surface, true, listOf(strip(edge(0), edge(1))), FaceName("wall"))
    }

    @Test
    fun neighbouringCylindersShareTheSweepProof() {
        for (size in listOf(10, 1_000)) {
            val net = Counted(size)
            val flank = wall(net, 1.0)
            assertTrue(reachApart(tube, flank, fit, fit.linear))
            val before = net.reads
            assertTrue(reachApart(flank, tube, fit, fit.linear))
            assertEquals(0, net.reads - before)
        }
    }

    @Test
    fun aCylinderCuttingTheOffsetStillNeedsItsIntersection() {
        val net = Counted(10).map { row -> row.map { it + Vec3.Y } }
        assertFalse(reachApart(tube, wall(net, 0.8), fit, fit.linear))
    }
}
