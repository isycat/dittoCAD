package dittocad.kernel

import dittocad.kernel.boolean.Arrangement
import dittocad.kernel.boolean.EdgeRegistry
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * A file's edges that lie off where they should, met by a face level with the edge (the M10 coupler's thread, its top
 * edge half a micron off the thread's face and its side ending a third of a micron along the top edge from its corner, under the
 * collet body's flange level with the coupler's top). The cut where the flange meets the thread ran beside the top edge
 * and stopped where the side's curve ends, not at the corner: a sliver between, and the collision refused.
 */
class LooseEdgeAlongAFaceTest {
    /** A side whose curve ends beside its corner is crossed there at the corner: it is not split beside it. */
    @Test
    fun aFaceCrossingAnEdgeWhereItsCurveEndsMeetsItsCorner() {
        val block = shortened(box(LONG, DEEP, HIGH, Vec3.ZERO, "block"))
        val tool = box(LONG + 2 * OVER, 2 * OVER, HIGH, Vec3(-OVER, -OVER, HIGH), "tool")
        val front = block.faces.single { face -> face.edges.all { abs(it.midpoint.y) < 1e-9 } }
        val pieces = Arrangement(block, tool, Tolerance.DEFAULT).split(front)
        val corners = block.vertices.filter { abs(it.position.y) < 1e-9 && abs(it.position.z - HIGH) < 1e-9 }.map { it.position }
        val beside = pieces.flatMap { it.edges }.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
            .filter { vertex -> corners.any { vertex.position.distanceTo(it) in 1e-9..1e-3 } }
        assertEquals(emptyList(), beside.map { it.position }, "vertices beside the top corners")
    }

    /** A curve beside a file's loose edge, between its ends, no further off than the edge strays, is that edge. */
    @Test
    fun aCurveAsFarBesideALooseEdgeAsItStraysIsIt() {
        val (start, end) = Vertex(Vec3.ZERO) to Vertex(Vec3(LONG, 0.0, 0.0))
        val loose = Edge(Line(Vec3(0.0, STRAY, 0.0), Vec3.X), 0.0, LONG, start, end)
        val registry = EdgeRegistry(Tolerance.DEFAULT, Tolerance.DEFAULT, mapOf(loose to STRAY))
        val kept = registry.obtain(loose.curve, 0.0, LONG, start, end, whole = loose)
        val beside = registry.obtain(Line(Vec3.ZERO, Vec3.X), 0.0, LONG, start, end)
        assertSame(kept, beside, "the curve beside the loose edge")
    }

    /**
     * [block] with the uprights of its front written [STRAY] inward along the top's front edge, their curves ending level
     * with the top that far from the corners they end at, as a file's fitted edges may.
     */
    private fun shortened(block: Body): Body {
        val uprights = block.edges.filter { edge -> abs(edge.midpoint.y) < 1e-9 && abs(edge.midpoint.z - HIGH / 2) < 1e-9 }
        val moved = uprights.associateWith { upright ->
            val line = upright.curve as Line
            val inward = if (upright.midpoint.x < LONG / 2) Vec3.X else -Vec3.X
            Edge(Line(line.origin + inward * STRAY, line.direction), upright.start, upright.end, upright.startVertex, upright.endVertex)
        }
        val retraced = { loop: Loop -> Loop(loop.coedges.map { use -> moved[use.edge]?.let { Coedge(it, use.forward) } ?: use }) }
        return Body(block.faces.map { Face(it.surface, it.forward, it.loops.map(retraced), it.name, it.origins) })
    }

    private companion object {
        const val LONG = 10.0
        const val DEEP = 6.0
        const val HIGH = 4.0
        const val OVER = 1.0
        const val STRAY = 3e-4
    }
}
