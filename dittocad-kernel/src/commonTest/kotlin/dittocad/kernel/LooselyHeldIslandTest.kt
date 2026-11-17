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
import kotlin.test.assertTrue

private const val WIDE = 20.0
private const val FROM = 5.0
private const val TO = 15.0

/** How far a file's fit leaves the island's corners off its sides, of the order a public bottle's wall lies off its seams. */
private const val OFF = 1e-3

/**
 * A flat face cut by an island that touches none of its sides, the island's corners held as loosely as a file's fit
 * leaves them: each side lies a micron off the corners it runs between. A public bottle's wall is cut so, the cut's
 * lines exactly on the wall and their corners on the seams its file fitted. The face parts in two, the island and
 * the face round it with the island for its hole. Before, the island's own outline, run the other way, was judged at
 * its sides' middles, which lie a micron inside the outline drawn through its corners, and was given to the island
 * as its hole: the face on the cut held the wall's outline twice, and the cut was refused as three face sides at one
 * edge.
 */
class LooselyHeldIslandTest {
    private fun square(from: Double, to: Double, off: Double): List<Edge> {
        val corners = listOf(Vec3(from, from, 0.0), Vec3(to, from, 0.0), Vec3(to, to, 0.0), Vec3(from, to, 0.0)).map(::Vertex)
        val middle = Vec3((from + to) / 2, (from + to) / 2, 0.0)
        return corners.indices.map { at ->
            val (start, end) = corners[at] to corners[(at + 1) % corners.size]
            val along = (end.position - start.position).normalized()
            val inward = (middle - start.position).let { it - along * (it dot along) }.normalized()
            Edge(Line(start.position + inward * off, along), 0.0, to - from, start, end)
        }
    }

    private fun assertIslandAndFaceRoundIt(off: Double) {
        val around = square(0.0, WIDE, 0.0).map { Coedge(it, true) }
        val regions = RegionTracer(Plane(Frame.WORLD), true, Tolerance.DEFAULT).trace(around, square(FROM, TO, off))
        assertEquals(listOf(1, 2), regions.map { it.size }.sorted(), "the loops of the faces, sides $off off the corners:")
        val round = regions.single { it.size == 2 }.flatMap { it.coedges }
        assertTrue(round.containsAll(around), "the face round the island keeps its sides")
    }

    @Test
    fun anIslandWhoseSidesLieInsideItsCornersPartsTheFaceInTwo() = assertIslandAndFaceRoundIt(OFF)

    @Test
    fun anIslandWhoseSidesLieOutsideItsCornersPartsTheFaceInTwo() = assertIslandAndFaceRoundIt(-OFF)
}
