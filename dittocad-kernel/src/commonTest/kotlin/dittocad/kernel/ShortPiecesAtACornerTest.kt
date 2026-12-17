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
 * A face split along a cut from a corner where its outline runs on in pieces shorter than the tolerance either side, as
 * where another solid's edge crossed a wheel's wall within the tolerance for two thousandths of a millimetre: the two
 * short pieces leave the corner opposite ways and are told apart by their angle, so the face falls into its two halves.
 */
class ShortPiecesAtACornerTest {
    @Test
    fun aCutFromACornerBetweenShortPiecesSplitsTheFaceInTwo() {
        val corners = listOf(
            Vec3(0.0, 0.0, 0.0),
            Vec3(HALF - IN * RUN, -IN * RISE, 0.0),
            Vec3(HALF, 0.0, 0.0),
            Vec3(HALF + OUT * RUN, OUT * RISE, 0.0),
            Vec3(SIDE, 0.0, 0.0),
            Vec3(SIDE, SIDE, 0.0),
            Vec3(HALF, SIDE, 0.0),
            Vec3(0.0, SIDE, 0.0),
        ).map(::Vertex)
        val outline = corners.indices.map { i -> Coedge(edge(corners[i], corners[(i + 1) % corners.size]), true) }
        val cut = edge(corners[2], corners[6])
        val regions = RegionTracer(Plane(Frame.WORLD), true, Tolerance(TOLERANCE)).trace(outline, listOf(cut))
        assertEquals(2, regions.size)
        assertEquals(listOf(1, 1), regions.map { it.size })
        assertEquals(listOf(5, 5), regions.map { it.single().coedges.size }.sorted())
    }

    private fun edge(from: Vertex, to: Vertex): Edge {
        val length = from.position.distanceTo(to.position)
        return Edge(Line(from.position, (to.position - from.position) / length), 0.0, length, from, to)
    }

    private companion object {
        const val SIDE = 10.0
        const val HALF = 5.0
        const val IN = 0.0017
        const val OUT = 0.0015
        const val RUN = 0.98
        const val RISE = 0.197
        const val TOLERANCE = 0.00124
    }
}
