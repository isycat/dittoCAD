package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.fail

/**
 * A part seated on a block, its underside level with the block's top and its rounded lip rising from the block's top
 * front edge (a cowling's flat underside and rounded rim over a fan seated in it), with a tab reaching into the block
 * elsewhere. The block's edge is cut along on two of the part's faces, the underside it lies in and the lip it rises
 * from, and the faces either side of it are two faces of the block, both outside the part: that is no cut left unfound.
 */
class RoundAlongAnEdgeTest {
    @Test
    fun aLipRisingFromAnEdgeIsNoCutLeftUnfound() {
        val block = box(LONG, DEEP, HIGH, Vec3(0.0, 0.0, -HIGH), "block")
        val slab = box(6.0, 2.0, 1.0, Vec3(2.0, -1.0, 0.0), "slab")
        val corner = box(6.0, 1.0, 1.0, Vec3(2.0, -1.0, 0.0), "corner")
        val round = cylinder(1.0, 6.0, frame = Frame(Vec3(2.0, 0.0, 1.0), Vec3.Y, Vec3.Z), name = "round")
        val lipped = Booleans.subtract(slab, Booleans.subtract(corner, round).orThrow()).orThrow()
        val tab = box(2.0, 0.5, 1.5, Vec3(4.0, 0.25, -1.0), "tab")
        val part = loosened(Booleans.union(lipped, tab).orThrow())
        listOf(block to part, part to block).forEach { (target, tool) ->
            when (val met = Booleans.intersect(target, tool)) {
                is Outcome.Done -> assertNear(2.0 * 0.5 * 1.0, MassProperties.of(met.value).volume, 1e-9, "what the two share")
                is Outcome.Failed -> fail("refused: ${met.failure}")
            }
        }
    }

    /**
     * [part] with its rim, where its underside turns into its lip, written [STRAY] above where they meet, and its top back
     * edge [FAR] out, as a file's edges may be: the part is worked on at the model's own tolerance.
     */
    private fun loosened(part: Body): Body {
        val rim = part.edges.single { edge -> edge.midpoint.let { abs(it.y) < 1e-9 && abs(it.z) < 1e-9 } }
        val heel = part.edges.single { edge -> edge.midpoint.let { abs(it.y - 1.0) < 1e-9 && abs(it.z - 1.0) < 1e-9 } }
        val moved = mapOf(rim to Vec3(0.0, 0.0, STRAY), heel to Vec3(0.0, FAR, FAR)).mapValues { (edge, off) ->
            val line = edge.curve as Line
            Edge(Line(line.origin + off, line.direction), edge.start, edge.end, edge.startVertex, edge.endVertex)
        }
        val retraced = { loop: Loop -> Loop(loop.coedges.map { use -> moved[use.edge]?.let { Coedge(it, use.forward) } ?: use }) }
        return Body(part.faces.map { Face(it.surface, it.forward, it.loops.map(retraced), it.name, it.origins) })
    }

    private companion object {
        const val STRAY = 3e-7
        const val FAR = 2e-3
        const val LONG = 10.0
        const val DEEP = 4.0
        const val HIGH = 3.0
    }
}
