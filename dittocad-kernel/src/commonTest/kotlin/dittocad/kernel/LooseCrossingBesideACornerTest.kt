package dittocad.kernel

import dittocad.kernel.boolean.Arrangement
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A slab's sloping face crossing a block's bottom corner, the slab's loose edge crossing the block's side a few microns
 * above the bottom (a thread's seam, written 8 microns off its faces, crossing a cowling's side 19 microns above the
 * cowling's bottom). The crossing lies on the side, not on the bottom: the curve where the bottom meets the sloping face
 * passes it within as far as the edge is held loosely, and does not stop there. Stopped there, the bottom's cut to the
 * corner and the side's were taken for one edge, and the side's pieces did not close.
 */
class LooseCrossingBesideACornerTest {
    @Test
    fun aLooseEdgeCrossingASideJustAboveTheBottomIsNotOnTheBottom() {
        listOf(2e-3, 5e-3).forEach { above ->
            val block = box(BLOCK, BLOCK, BLOCK, Vec3(-BLOCK, -BLOCK / 2, 0.0), "block")
            val (exact, through) = slab(above)
            val bottom = block.faces.single { face -> face.edges.all { abs(it.midpoint.z) < 1e-9 } }
            val off = Arrangement(block, loosened(exact, through), Tolerance.DEFAULT).split(bottom).flatMap { it.edges }
                .flatMap { listOf(it.startVertex.position, it.endVertex.position) }.filter { abs(it.z) > Tolerance.DEFAULT.linear }
            assertEquals(emptyList(), off, "corners of the bottom's pieces off the bottom, $above above")
        }
    }

    /**
     * A slab whose base slopes at [SLOPE] across the block's bottom corner through the origin, level [TURN] off the
     * corner's edge, one edge of it falling at [FALL] from the block's side [above] the bottom to the bottom; with a
     * point on that edge.
     */
    private fun slab(above: Double): Pair<Body, Vec3> {
        val level = Vec3(sin(TURN), cos(TURN), 0.0)
        val up = Vec3(-cos(TURN), sin(TURN), 0.0) * cos(SLOPE) + Vec3(0.0, 0.0, sin(SLOPE))
        val rise = above / sin(SLOPE)
        val side = Vec2(rise * cos(SLOPE) * cos(TURN) / sin(TURN), rise)
        val foot = Vec2(side.x - sqrt((above / FALL).let { it * it } - side.y * side.y), 0.0)
        val way = side - foot
        val inward = Vec2(way.y, -way.x) * (WIDE / way.length)
        // On past the side and the bottom, as far again as the slab is thick.
        val past = way * (THICK * sin(SLOPE) / above)
        val top = side + past
        val bottom = foot - past
        val profile = Profile.polygon(listOf(bottom, top, top + inward, bottom + inward))
        val frame = Frame(Vec3.ZERO, level, up)
        val middle = (foot + side) * HALF
        return Solids.extrude(profile, frame, THICK, "slab").orThrow() to frame.toWorld(Vec3(middle.x, middle.y, 0.0))
    }

    /** [slab] with its edge through [through], the block's side, written [STRAY] off the sloping base, as a file's fitted edge may be. */
    private fun loosened(slab: Body, through: Vec3): Body {
        val falling = slab.edges.single { it.distanceTo(through) < 1e-9 }
        val sloping = slab.faces.single { falling in it.edges && abs(it.surface.signedDistance(Vec3.ZERO)) < 1e-9 }
        val off = sloping.surface.normal(sloping.surface.parameters(falling.midpoint)) * STRAY
        val line = falling.curve as Line
        val moved = Edge(Line(line.origin + off, line.direction), falling.start, falling.end, falling.startVertex, falling.endVertex)
        val retraced = { loop: Loop -> Loop(loop.coedges.map { use -> if (use.edge === falling) Coedge(moved, use.forward) else use }) }
        return Body(slab.faces.map { Face(it.surface, it.forward, it.loops.map(retraced), it.name, it.origins) })
    }

    private companion object {
        const val BLOCK = 4.0
        const val SLOPE = 0.47
        const val TURN = 0.14
        const val FALL = 0.03
        const val WIDE = 2.0
        const val THICK = 1.0
        const val STRAY = 8e-3
        const val HALF = 0.5
    }
}
