package dittocad.kernel

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.withRetracedEdgesParted
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.withLoops
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A block with a slot along it whose one side, run on down past the slot's floor, passes through the block's corner. As
 * two fillets that met past the floor leave it where they come off, its end face is in two pieces either side of that
 * line, and the slot's side holds the line: its outline runs up from the corner along its whole edge with one piece, and
 * back down to the corner by a second edge with the other, as far as the floor. The line bounds nothing of the side: it
 * parts only the two pieces, which lie on one surface, and they are one face again.
 */
class RetracedEdgesPartedTest {
    @Test
    fun anEdgeAnOutlineRunsOutAlongAndBackByAnotherPartsOnlyTheFacesAcross() {
        val outline = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 20.0), Vec2(30.0, 20.0), FLOOR, TOP, Vec2(0.0, 20.0))
        val block = Solids.extrude(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), LONG, "block").orThrow()
        val at = { p: Vec2 -> block.vertices.single { it.position.distanceTo(Vec3(p.x, p.y, LONG)) <= NEAR } }
        val (corner, floor, top) = Triple(at(Vec2(0.0, 0.0)), at(FLOOR), at(TOP))
        val rim = block.edges.single { setOf(it.startVertex, it.endVertex) == setOf(floor, top) }
        val (ends, sides) = block.facesOn(rim).partition { face -> face.edges.all { it.midpoint.z > LONG - NEAR } }
        val (end, side) = ends.single() to sides.single()
        val line = Line(corner.position, (top.position - corner.position).normalized())
        val long = Edge(line, 0.0, corner.position.distanceTo(top.position), corner, top)
        val short = Edge(line, 0.0, corner.position.distanceTo(floor.position), corner, floor)
        val uses = end.loops.single().coedges
        val from = uses.indexOfFirst { it.edge === rim }
        val round = uses.drop(from) + uses.take(from)
        // The end face's outline from the rim on: the rim, on round to the corner, and on round back to the floor.
        val toCorner = round.drop(1).takeWhile { it.startVertex !== corner && it.endVertex !== corner }.size + 2
        val upward = round.first().endVertex === top
        val (first, second) = round.subList(1, toCorner) to round.drop(toCorner)
        val (beside, beyond) = if (upward) first to second else second to first
        val besideLoop = if (upward) listOf(Coedge(long, true)) + beside else beside + Coedge(long, false)
        val beyondLoop = if (upward) beyond + Coedge(short, false) else listOf(Coedge(short, true)) + beyond
        val pieces = listOf(
            end.withLoops(listOf(Loop(besideLoop))),
            Face(end.surface, end.forward, listOf(Loop(beyondLoop)), FaceName("block.end.2")),
        )
        val held = side.withLoops(
            side.loops.map { loop ->
                Loop(
                    loop.coedges.flatMap { use ->
                        when {
                            use.edge !== rim -> listOf(use)
                            use.startVertex === top -> listOf(Coedge(long, false), Coedge(short, true))
                            else -> listOf(Coedge(short, false), Coedge(long, true))
                        }
                    },
                )
            },
        )
        val parted = Body(block.faces.flatMap { if (it === end) pieces else listOf(if (it === side) held else it) })
        val made = parted.withRetracedEdgesParted(Tolerance.DEFAULT)
        assertEquals(block.faces.size, made.faces.size, "the two pieces are one face")
        assertEquals(block.properties.volume, checkedProperties(made).volume, NEAR)
        val kept = made.faces.single { it.name == side.name }
        assertTrue(kept.edges.none { it === long || it === short }, "the side's edge runs from the floor up")
        assertEquals(side.edges.size, kept.edges.size)
    }

    private companion object {
        val FLOOR = Vec2(10.0, 10.0)
        val TOP = Vec2(20.0, 20.0)
        const val LONG = 30.0
        const val NEAR = 1e-9
    }
}
