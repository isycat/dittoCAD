package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Collapse
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

private const val ROUND = 0.3
private const val FLOOR = 3.0

/**
 * A groove's floor rounded into one wall, the round written as two pieces of one cylinder that meet along a line of it
 * from end to end, as a file writes the rounds at the foot of a graduation ring's marks (the reference Wabeco assembly).
 * Each piece runs smoothly into one side alone, and each was read as a round of its own between the other piece and
 * that side: taken off and put back, "the faces no longer meet, so it has no edge to round". The pieces are one round
 * between the floor and the wall: either piece moved, or the wall, comes out as the same move of the round written
 * whole.
 */
class SplitFilletMoveTest {
    @Test
    fun eitherPieceMovedIsTheWholeRoundMoved() {
        val whole = grooved()
        val round = whole.faces.single { it.surface is Cylinder }.name
        val split = lengthwise(whole, round)
        for (by in listOf(0.05, -0.05)) {
            val wanted = Shells.moveFace(whole, round, by).orThrow().properties.volume
            for (piece in listOf("a", "b")) {
                val moved = Shells.moveFace(split, FaceName("${round.value}.$piece"), by).orThrow()
                assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "piece $piece moved $by: the check")
                assertNear(wanted, moved.properties.volume, 1e-9, "piece $piece moved $by, beside the whole round moved:")
            }
        }
    }

    /**
     * The round's two pieces closed up together close to the one edge the round rounded, between its two ends: each
     * closing alone, with one rail, closed the seam between them to a point and brought the round's two ends together.
     */
    @Test
    fun thePiecesCloseToTheOneEdgeTheyRounded() {
        val whole = grooved()
        val split = lengthwise(whole, whole.faces.single { it.surface is Cylinder }.name)
        val closed = Collapse(split, split.faces.filter { it.surface is Cylinder }.toSet(), Tolerance.DEFAULT.linear).result()
        val ends = closed.faces.filter { face -> (face.surface as? Plane)?.let { abs(it.frame.z.x) > 0.99 } == true }
        val corners = ends.map { end -> end.edges.flatMap { listOf(it.startVertex, it.endVertex) }.toSet() }
        assertEquals(emptySet(), corners.first().intersect(corners.last()), "corners shared by the round's two ends")
        assertEquals(whole.faces.size - 1, closed.faces.size, "the faces left once the round has closed")
    }

    @Test
    fun theWallMovedIsTheWallMovedBesideTheWholeRound() {
        val whole = grooved()
        val split = lengthwise(whole, whole.faces.single { it.surface is Cylinder }.name)
        val wall = whole.faces.single { face ->
            val plane = face.surface as? Plane
            plane != null && abs(plane.frame.origin.y + 1.0) < 1e-9 && abs(plane.frame.z.y) > 0.99
        }.name
        for (by in listOf(0.05, -0.05)) {
            val wanted = Shells.moveFace(whole, wall, by).orThrow().properties.volume
            val moved = Shells.moveFace(split, wall, by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "the wall moved $by: the check")
            assertNear(wanted, moved.properties.volume, 1e-9, "the wall moved $by, beside it moved by the whole round:")
        }
    }

    /** A block with a groove along x, its floor rounded [ROUND] into the wall at y = -1. */
    private fun grooved(): Body {
        val block = Solids.box(Vec3(20.0, 20.0, 10.0), "a", Frame(Vec3(-10.0, -10.0, -5.0), Vec3.X, Vec3.Y)).orThrow()
        val groove = Solids.box(Vec3(30.0, 2.0, 4.0), "g", Frame(Vec3(-15.0, -1.0, FLOOR), Vec3.X, Vec3.Y)).orThrow()
        val cut = Booleans.subtract(block, groove).orThrow()
        val foot = cut.edges.single { edge ->
            edge.curve is Line &&
                listOf(edge.startVertex, edge.endVertex).all { abs(it.position.y + 1.0) < 1e-9 && abs(it.position.z - FLOOR) < 1e-9 }
        }
        return Blends.fillet(cut, listOf(foot), ROUND, "r").orThrow()
    }

    /**
     * [body] with its round [name] in two pieces `name.a` and `name.b`, parted along the line of the cylinder through
     * the middle of each end arc.
     */
    private fun lengthwise(body: Body, name: FaceName): Body {
        val round = body.faces.single { it.name == name }
        val arcs = round.edges.filter { it.curve is Circle }
        val halves = arcs.associateWith { arc ->
            val middle = (arc.start + arc.end) / 2
            val at = Vertex(arc.curve.point(middle))
            Edge(arc.curve, arc.start, middle, arc.startVertex, at) to Edge(arc.curve, middle, arc.end, at, arc.endVertex)
        }
        val (one, other) = arcs.map { halves.getValue(it).first.endVertex }
        val length = one.position.distanceTo(other.position)
        val seam = Edge(Line(one.position, (other.position - one.position).normalized()), 0.0, length, one, other)
        val split = { coedge: Coedge ->
            halves[coedge.edge]?.let { (first, second) ->
                (if (coedge.forward) listOf(first, second) else listOf(second, first)).map { Coedge(it, coedge.forward) }
            } ?: listOf(coedge)
        }
        val around = round.loops.single().coedges.flatMap(split)
        // Each piece runs from one middle round to the other, and back along the seam.
        val piece = { from: Vertex, to: Vertex ->
            val start = around.indexOfFirst { it.startVertex === from }
            val run = (
                around.indices.map {
                    around[(start + it) % around.size]
                }
                ).let { all -> all.take(all.indexOfFirst { it.endVertex === to } + 1) }
            Loop(run + Coedge(seam, seam.startVertex === to))
        }
        val pieces = listOf(piece(one, other) to "a", piece(other, one) to "b").map { (loop, tag) ->
            FaceName("${name.value}.$tag").let { Face(round.surface, round.forward, listOf(loop), it, setOf(it)) }
        }
        val others = body.faces.filter { it !== round }.map { face ->
            Face(face.surface, face.forward, face.loops.map { loop -> Loop(loop.coedges.flatMap(split)) }, face.name, face.origins)
        }
        return Body(others + pieces).also {
            assertEquals(emptyList(), BodyCheck.findings(it).map { f -> f.message }, "the split body is sound")
        }
    }
}
