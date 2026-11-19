package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.withSharedEdgesSeparated
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SIZE = 2.0
private const val MOVE = 0.05

/**
 * Two blocks that touch only along a line, as a file writes them in one solid: one edge the four faces there share,
 * as the slots of a motor's encoder disc meeting on its axis (cut bench motor "solid 3799": 64 faces on one
 * edge). Read so, each two faces that close a shell there have their own edge, and a face beside the line
 * moves as one beside any edge does.
 */
class SharedEdgeReadTest {
    /** The two blocks with the edges along their line of touching made one, used by all four faces there. */
    private fun asAFileWritesIt(): Body {
        val apart = Booleans.union(box(SIZE, SIZE, SIZE), box(SIZE, SIZE, SIZE, Vec3(SIZE, SIZE, 0.0), "other")).orThrow()
        // One vertex at each place, and one edge between two places.
        val vertices = apart.edges.flatMap { listOf(it.startVertex, it.endVertex) }.groupBy { it.position }.mapValues { it.value.first() }
        val place = { edge: Edge -> setOf(edge.startVertex.position, edge.endVertex.position) }
        val one = apart.edges.groupBy(place).values.flatMap { same ->
            val first = same.first()
            val edge =
                Edge(
                    first.curve,
                    first.start,
                    first.end,
                    vertices.getValue(first.startVertex.position),
                    vertices.getValue(first.endVertex.position),
                )
            same.map { it to edge }
        }.toMap()
        return Body(
            apart.faces.map { face ->
                val loops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(one.getValue(it.edge), it.forward) }) }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            },
        )
    }

    private fun usesOf(body: Body) = body.faces.flatMap { face -> face.loops.flatMap { loop -> loop.coedges.map { it.edge } } }
        .groupingBy { it }.eachCount()

    @Test
    fun aFaceBesideALineTwoBlocksTouchAlongMovesOnceItsEdgeIsParted() {
        val file = asAFileWritesIt()
        assertEquals(4, usesOf(file).values.max(), "the four faces at the line share one edge")
        val read = file.withSharedEdgesSeparated()
        assertEquals(2, usesOf(read).values.max(), "each two faces there have their own")
        // A face beside the line: one of the edges parted there is new.
        val face = read.faces.first { it.edges.any { edge -> edge !in usesOf(file) } }
        val made = Shells.moveFace(read, face.name, MOVE)
        assertTrue(made is Outcome.Done, "a face beside the line moves: $made")
        assertNear(checkedProperties(read).volume + SIZE * SIZE * MOVE, checkedProperties(made.value).volume, 1e-9, "by its slab:")
    }
}
