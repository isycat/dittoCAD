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

private const val SIDE = 0.2

/** How far the corner stands off where both its edges' curves end, along them: as a corner of the RC buggy's half shaft. */
private const val OFF = 0.0017

/**
 * A face cut from a corner that stands off where its edges' curves end, along them, parts in two. The ways out of a
 * corner are told apart by points a short way along each, and on the RC buggy's half shaft that way was shorter than
 * the corner stood off its ring's curve: the ring's two pieces leaving the corner either way both pointed the same way
 * from it, and the cut through the ring beside it was refused, "a split face's boundary does not close", as were 19
 * more pocket cuts there.
 */
class LooseCornerTraceTest {
    @Test
    fun aFaceCutFromALooseCornerPartsInTwo() {
        assertPartsInTwo(OFF)
        assertPartsInTwo(-OFF)
    }

    private fun assertPartsInTwo(off: Double) {
        val corners = listOf(Vec3.ZERO, Vec3(SIDE, 0.0, 0.0), Vec3(SIDE, SIDE, 0.0), Vec3(0.0, SIDE, 0.0)).map(::Vertex)
        val (start, right, top, left) = corners
        val middle = Vertex(Vec3(SIDE / 2, 0.0, 0.0))
        val above = Vertex(Vec3(SIDE / 2, SIDE, 0.0))
        // The bottom side in two, both pieces' curves meeting OFF past the middle corner, along the side.
        val bend = SIDE / 2 + off
        val line = { from: Vertex, to: Vertex ->
            Edge(Line(from.position, (to.position - from.position).normalized()), 0.0, from.position.distanceTo(to.position), from, to)
        }
        val first = Edge(Line(Vec3.ZERO, Vec3.X), 0.0, bend, start, middle)
        val second = Edge(Line(Vec3.ZERO, Vec3.X), bend, SIDE, middle, right)
        // Read from the second piece on, so the two ways out of the corner are met in the order that went wrong.
        val around = listOf(second, line(right, top), line(top, above), line(above, left), line(left, start), first).map {
            Coedge(it, true)
        }
        val regions = RegionTracer(Plane(Frame.WORLD), true, Tolerance.DEFAULT).trace(around, listOf(line(middle, above)))
        assertEquals(listOf(1, 1), regions.map { it.size }, "two faces of one loop each, the curves meeting $off past the corner")
        assertEquals(listOf(4, 4), regions.map { it.single().coedges.size }.sorted(), "each a four-sided half")
    }
}
