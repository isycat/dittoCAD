package dittocad.kernel

import dittocad.kernel.boolean.Arrangement
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * A file's edge written beside where its faces meet, and the corner of another part standing on the face just inside
 * it, as near the edge as the edge strays (a fan seated against a cowling, the fan's edge along the cowling's fitted
 * rim). The corner lies on the edge as nearly as the file says where the edge is, and splits it.
 */
class LooseBrowCrossedBesideTest {
    @Test
    fun aCornerAsNearALooseEdgeAsItStraysSplitsIt() {
        val block = loosened(box(LONG, DEEP, HIGH, name = "block"))
        // A square post turned a quarter of a right angle, its corner on the top just inside the edge, its sides leaving it
        // into the block.
        val corner = Vec3(LONG / 2, -OUT, HIGH)
        val tool = box(SIDE, SIDE, 2.0, corner - Vec3(0.0, 0.0, 1.0), "post").transformed(Transform.rotation(Vec3.Z, PI / 4, corner))
        val front = block.faces.single { it.name == FaceName("block.side0") }
        val worked = Tolerance.DEFAULT.meeting(block, tool)
        val ends = Arrangement(block, tool, worked).split(front).flatMap { it.edges }
            .flatMap { listOf(it.startVertex.position, it.endVertex.position) }
        assertTrue(ends.any { it.distanceTo(corner) <= worked.linear }, "the edge is split where the post's corner stands beside it")
        listOf(block to tool, tool to block).forEach { (target, other) ->
            when (val met = Booleans.intersect(target, other)) {
                is Outcome.Done -> assertNear(SIDE * SIDE, MassProperties.of(met.value).volume, 1e-6, "what the two share")
                is Outcome.Failed -> fail("refused: ${met.failure}")
            }
        }
    }

    /**
     * [block] with its top front edge written [STRAY] behind its front face, level with its top, and its bottom back
     * edge [FAR] out, as a file's edges may be: the block meets another at the accuracy its brow holds to, the heel held
     * as loosely as it lies.
     */
    private fun loosened(block: Body): Body {
        val brow = block.edges.single { edge -> edge.midpoint.let { abs(it.y) < 1e-9 && abs(it.z - HIGH) < 1e-9 } }
        val heel = block.edges.single { edge -> edge.midpoint.let { abs(it.y - DEEP) < 1e-9 && abs(it.z) < 1e-9 } }
        val moved = mapOf(brow to Vec3(0.0, STRAY, 0.0), heel to Vec3(0.0, FAR, -FAR)).mapValues { (edge, off) ->
            val line = edge.curve as Line
            Edge(Line(line.origin + off, line.direction), edge.start, edge.end, edge.startVertex, edge.endVertex)
        }
        val retraced = { loop: Loop -> Loop(loop.coedges.map { use -> moved[use.edge]?.let { Coedge(it, use.forward) } ?: use }) }
        return Body(block.faces.map { Face(it.surface, it.forward, it.loops.map(retraced), it.name, it.origins) })
    }

    private companion object {
        const val LONG = 10.0
        const val SIDE = 2.0
        const val DEEP = 4.0
        const val HIGH = 3.0
        const val STRAY = 8e-7

        /** How far in front of the block's front the post's corner stands: behind it, between it and the edge as written. */
        const val OUT = -5e-7
        const val FAR = 2e-3
    }
}
