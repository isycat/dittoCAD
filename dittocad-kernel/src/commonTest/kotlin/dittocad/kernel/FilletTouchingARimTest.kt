package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A fillet round a slot's rim that reaches the block's edge at one point of the slot's round end: the two share a vertex there, and the top
 * face has one outline, along the block's edges and round the fillet.
 */
class FilletTouchingARimTest {
    private val block = plain()
    private val file = joinedAtTheTouch(Blends.fillet(block, rim(block), RADIUS, "round").orThrow())

    @Test
    fun theFilletComesOffAndLeavesTheHoleSharp() {
        val sharp = Rounds.remove(file, rounds(file)).orThrow()
        assertNear(WIDE * WIDE * HIGH - (PI * HOLE * HOLE + 2 * HOLE * LONG) * HIGH, checkedProperties(sharp).volume)
        assertEquals(block.faces.size, sharp.faces.size)
        assertEquals(2, top(sharp).loops.size)
    }

    @Test
    fun theFilletIsMadeSmaller() {
        val small = Rounds.resize(file, rounds(file), RADIUS / 2).orThrow()
        val asked = Blends.fillet(block, rim(block), RADIUS / 2, "round").orThrow()
        assertNear(checkedProperties(asked).volume, checkedProperties(small).volume)
        assertEquals(asked.faces.size, small.faces.size)
        assertEquals(2, top(small).loops.size)
    }

    /** [made] with the block's edge and the fillet's cut where they touch, at a vertex they share, as files write it. */
    private fun joinedAtTheTouch(made: Body): Body {
        val touch = Vertex(Vec3(0.0, WIDE / 2, HIGH))
        val pieces = top(made).edges.filter { it.distanceTo(touch.position) <= Tolerance.DEFAULT.linear }.associateWith { edge ->
            val at = edge.parameterOf(touch.position)
            listOf(Edge(edge.curve, edge.start, at, edge.startVertex, touch), Edge(edge.curve, at, edge.end, touch, edge.endVertex))
        }
        val cut = { use: Coedge ->
            val uses = pieces[use.edge]?.map { Coedge(it, use.forward) } ?: listOf(use)
            if (use.forward) uses else uses.reversed()
        }
        return Body(
            made.faces.map { face ->
                val loops = face.loops.map { loop -> loop.coedges.flatMap(cut) }
                val (met, others) = loops.partition { uses -> uses.any { it.startVertex === touch } }
                val round = met.flatMap { uses ->
                    val from = uses.indexOfFirst { it.startVertex === touch }
                    uses.drop(from) + uses.take(from)
                }
                if (met.isEmpty()) face else face.withLoops(listOf(Loop(round)) + others.map(::Loop))
            },
        )
    }

    private fun rounds(body: Body): Set<FaceName> = body.faces.map { it.name }.filterTo(LinkedHashSet()) { it.value.startsWith("round") }

    private fun rim(body: Body): List<Edge> = body.edges.filter { edge ->
        val at = edge.midpoint
        at.z == HIGH && at.x > 0.0 && at.x < WIDE && at.y > 0.0 && at.y < WIDE
    }

    private fun top(body: Body): Face = body.faces.single { face -> face.name.value == "block.top" }

    private fun plain(): Body {
        val whole = Solids.box(Vec3(WIDE, WIDE, HIGH), "block").orThrow()
        val ends = listOf(HOLE + RADIUS, HOLE + RADIUS + LONG).mapIndexed { index, x ->
            Solids.cylinder(HOLE, HIGH + 2, "end$index", Frame(Vec3(x, WIDE / 2, -1.0), Vec3.X, Vec3.Y)).orThrow()
        }
        val between = Solids.box(Vec3(LONG, 2 * HOLE, HIGH + 2), "slot", Frame(Vec3(HOLE + RADIUS, WIDE / 2 - HOLE, -1.0), Vec3.X, Vec3.Y))
        return Booleans.subtract(whole, Booleans.union(Booleans.union(ends[0], ends[1]).orThrow(), between.orThrow()).orThrow()).orThrow()
    }

    private companion object {
        const val WIDE = 20.0
        const val HIGH = 10.0
        const val HOLE = 3.0
        const val LONG = 6.0
        const val RADIUS = 1.0
    }
}
