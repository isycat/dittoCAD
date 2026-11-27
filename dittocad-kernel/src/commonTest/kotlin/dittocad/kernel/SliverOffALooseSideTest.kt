package dittocad.kernel

import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A face cut along one of its sides, nearer the side than the side's curve stands off its vertex, parts in a sliver and
 * the rest. The ways out of the vertex are told by where each curve leaves, and the side's curve leaves from below the
 * vertex, so the side seemed to leave left of the cut, which lies left of it all along, and the boundary did not close
 * (a bevel gear's flank cut by the other gear's back cone, the flank's edge written 3 microns off its vertex). Each is
 * placed by the side of the other's curve it lies on.
 */
class SliverOffALooseSideTest {
    @Test
    fun aCutBesideALooseSidePartsASliverOff() {
        val corner = Vertex(Vec3.ZERO)
        val end = Vertex(Vec3(LENGTH, 0.0, 0.0))
        val beside = Vertex(Vec3(LENGTH, GAP, 0.0))
        val top = Vertex(Vec3(LENGTH, HEIGHT, 0.0))
        val left = Vertex(Vec3(0.0, HEIGHT, 0.0))
        val line = { from: Vec3, a: Vertex, b: Vertex ->
            Edge(Line(from, (b.position - from).normalized()), 0.0, from.distanceTo(b.position), a, b)
        }
        // The side's curve starts OFF below the corner it leaves.
        val side = line(Vec3(0.0, -OFF, 0.0), corner, end)
        val rest = listOf(end to beside, beside to top, top to left, left to corner)
        val sides = listOf(side) + rest.map { (a, b) -> line(a.position, a, b) }
        val around = sides.map { Coedge(it, true) }
        val cut = line(Vec3.ZERO, corner, beside)
        val regions = RegionTracer(Plane(Frame.WORLD), true, Tolerance.DEFAULT).trace(around, listOf(cut))
        assertEquals(listOf(1, 1), regions.map { it.size }, "two faces of one loop each")
        assertEquals(listOf(3, 4), regions.map { it.single().coedges.size }.sorted(), "a three-sided sliver and the four-sided rest")
    }

    private companion object {
        const val LENGTH = 1.0
        const val HEIGHT = 0.5
        const val GAP = 0.002
        const val OFF = 0.003
    }
}
