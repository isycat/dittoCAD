package dittocad.kernel

import dittocad.kernel.boolean.Arrangement
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LONG = 10.0
private const val DEEP = 6.0
private const val HIGH = 4.0

/** How far the block's top front edge drops below the top at its far end, falling evenly from nothing at its near end. */
private const val DROP = 2e-3

/** The tool resting on the top: where it starts along x, how long it is, how far it hangs over the front, how deep it reaches in, how high it is. */
private const val TOOL_AT = 4.0
private const val TOOL_LONG = 2.0
private const val OVERHANG = 3.0
private const val TOOL_DEEP = 2.0
private const val TOOL_HIGH = 1.0

/** The tool's peg reaching down into the block from its middle, a cube this wide, as a collet's thread reaches into a cowling. */
private const val PEG = 1.0

/** How nearly what the two share measures as the peg. */
private const val AS_THE_PEG = 1e-6

/**
 * A tool resting on a block's top with a peg down into it and hanging over its front, where the file wrote the block's top front edge falling
 * below the top by up to [DROP] (a collet's bottom resting on a cowling, the collet's thread edge in the bottom loose by
 * 87 nanometres). The tool's bottom edges lie in the top and cross the front's plane above that edge, nearer than it
 * strays: they leave the top there. Taken as passing the front by, they were not split, the top was cut by edges running
 * out past it, and the collision check was refused.
 */
class CrossingPastALooseBorderTest {
    /** The tool's bottom, lying on the top, is parted where the top ends: at the front, where each of its side edges crosses it. */
    @Test
    fun theToolsBottomIsPartedWhereItsEdgesLeaveTheTop() {
        val block = dropped(box(LONG, DEEP, HIGH))
        val resting = box(TOOL_LONG, TOOL_DEEP + OVERHANG, TOOL_HIGH, Vec3(TOOL_AT, -OVERHANG, HIGH), "tool")
        val bottom = resting.faces.single { face -> face.edges.all { abs(it.midpoint.z - HIGH) < 1e-9 } }
        val corners = Arrangement(block, resting, Tolerance.DEFAULT.over(block, resting)).split(bottom)
            .flatMap { it.edges }.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
        val parted = listOf(TOOL_AT, TOOL_AT + TOOL_LONG).map { x -> corners.any { it.distanceTo(Vec3(x, 0.0, HIGH)) <= DROP } }
        assertEquals(listOf(true, true), parted, "the bottom's pieces have corners where its side edges cross the front")
    }

    @Test
    fun anEdgeInAFaceCrossingANeighbourJustPastTheLooseEdgeBetweenThemLeavesTheFace() {
        val resting = box(TOOL_LONG, TOOL_DEEP + OVERHANG, TOOL_HIGH, Vec3(TOOL_AT, -OVERHANG, HIGH), "tool")
        val peg = box(PEG, PEG, PEG, Vec3(TOOL_AT + (TOOL_LONG - PEG) / 2, (TOOL_DEEP - PEG) / 2, HIGH - PEG), "peg")
        val tool = Booleans.union(resting, peg).orThrow()
        val volume = MassProperties.of(Booleans.intersect(dropped(box(LONG, DEEP, HIGH)), tool).orThrow()).volume
        assertTrue(abs(volume - PEG * PEG * PEG) <= AS_THE_PEG, "the block and a tool resting on it with a peg in it share $volume")
    }

    /** [block] with its edge along x at the top of its front falling within its front, to [DROP] below the top at its far end. */
    private fun dropped(block: Body): Body {
        val brow = block.edges.single { edge -> edge.midpoint.let { abs(it.y) < 1e-9 && abs(it.z - HIGH) < 1e-9 } }
        val line = brow.curve as Line
        val far = line.point(brow.end) - Vec3(0.0, 0.0, DROP)
        val near = line.point(brow.start)
        val moved = Edge(Line(near, (far - near).normalized()), 0.0, far.distanceTo(near), brow.startVertex, brow.endVertex)
        val retraced = { loop: Loop -> Loop(loop.coedges.map { use -> if (use.edge === brow) Coedge(moved, use.forward) else use }) }
        return Body(block.faces.map { Face(it.surface, it.forward, it.loops.map(retraced), it.name, it.origins) })
    }
}
