package dittocad.kernel

import dittocad.kernel.boolean.withSplitEdgesJoined
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A full round laid as two fillets of one surface, made one face, leaves the round's edge with a wall rounded after it
 * in two pieces, each on a curve of its own half (the door stop's rib, its radius 4 round over the radius 1 full round,
 * when radius 8 came off). Where the wall touches the round, the curve they meet in is a loop that leaves the touching
 * point and comes back to it. The two pieces are one edge: the curves are one, and the edge runs on to the loop's end.
 */
class TouchingLoopJoinTest {
    private val tolerance = Tolerance.DEFAULT

    /** An upright of radius 2 touching the side y = 0 along x = 9.3. */
    private val upright = Cylinder(Frame(Vec3(9.3, 2.0, 0.0), Vec3.X, Vec3.Y), 2.0)

    /** A rim's fillet of radius 3 under the top at 20, touching the side, its frame at [along] on its axis. */
    private fun rim(along: Double) = Cylinder(Frame(Vec3(along, 3.0, 17.0), Vec3.Y, Vec3.Z), 3.0)

    private fun loops(rim: Cylinder): List<TouchingBranch> {
        val met = intersect(upright, rim, tolerance)
        assertTrue(met is SurfaceIntersection.Curves, "the cylinders meet: $met")
        return met.curves.map { it as TouchingBranch }
    }

    /** The loop where the upright meets each of two framings of one rim's surface. */
    private fun sameLoopTwice(): Pair<TouchingBranch, TouchingBranch> {
        val first = loops(rim(-35.0)).first()
        val mid = first.point(first.span / 2)
        val second = loops(rim(-20.0)).single { it.point(it.parameter(mid)).distanceTo(mid) <= tolerance.linear }
        return first to second
    }

    @Test
    fun theLoopTwoFramingsOfOneSurfaceMeetAWallInIsOneCurve() {
        val (first, second) = sameLoopTwice()
        assertTrue(first.coincidesWith(second, tolerance), "one loop, however its surface was framed")
        assertTrue(second.coincidesWith(first, tolerance), "and the other way")
        val other = loops(rim(-35.0)).single { it !== first }
        assertTrue(!first.coincidesWith(other, tolerance), "the other loop through the touching point is another curve")
    }

    @Test
    fun twoPiecesOfTheLoopRunningOnToItsEndAreOneEdge() {
        val (first, second) = sameLoopTwice()
        joinsToTheEnd(first, second)
    }

    /** The loop reads its touching point at both its ends: a piece of one curve that runs on to that point joins all the same. */
    @Test
    fun twoPiecesOfOneCurveRunningOnToWhereItComesBackAreOneEdge() {
        val first = sameLoopTwice().first
        joinsToTheEnd(first, first)
    }

    /** Two pieces, the first on [first] and the second on [second], joined between the upright and the round. */
    private fun joinsToTheEnd(first: TouchingBranch, second: TouchingBranch) {
        val span = first.span
        val from = Vertex(first.point(0.3 * span))
        val between = Vertex(first.point(0.6 * span))
        val touch = Vertex(first.point(span))
        val one = Edge(first, 0.3 * span, 0.6 * span, from, between)
        val at = second.parameter(between.position)
        val onward = (second.derivative(at) dot first.derivative(0.6 * span)) > 0.0
        val other = if (onward) Edge(second, at, second.span, between, touch) else Edge(second, 0.0, at, touch, between)
        val closing =
            Edge(
                Line(touch.position, (from.position - touch.position).normalized()),
                0.0,
                touch.position.distanceTo(from.position),
                touch,
                from,
            )
        val uses = listOf(Coedge(one, true), Coedge(other, onward), Coedge(closing, true))
        val faces = listOf(
            Face(upright, true, listOf(Loop(uses)), FaceName("upright")),
            Face(rim(-35.0), true, listOf(Loop(uses.asReversed().map(Coedge::reversed))), FaceName("round")),
        )
        val joined = Body(faces).withSplitEdgesJoined(tolerance)
        assertEquals(2, joined.edges.size, "the two pieces of the loop are one edge, with the closing line: ${joined.edges}")
        val edge = joined.edges.single { it.curve !is Line }
        assertEquals(setOf(from, touch), setOf(edge.startVertex, edge.endVertex), "it runs from the first piece's start to the loop's end")
        assertEquals(0.7 * span, edge.end - edge.start, 1e-9, "along all of both pieces")
    }
}
