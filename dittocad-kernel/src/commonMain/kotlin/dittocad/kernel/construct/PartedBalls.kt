package dittocad.kernel.construct

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

/**
 * The balls where three rounds of a corner meet once some of the three are resized and the others are not: no ball
 * touches all three there, and the ball of the smaller size rolls on. Where one round is the smaller, it runs on between
 * the other two, up to the point both leave the wall between them at. Where two are, they run into each other round the
 * third, between it and the wall between the two: the ball's corner on that wall is parted, the face touching the wall along a line.
 */
internal class PartedBalls private constructor(val body: Body, val rolled: List<Rolled>) {
    /** The ball's face as the [round] of [size] it becomes, its middle line passing nearest [near]. */
    class Rolled(val round: Round, val size: Double, val near: Vec3)

    /** The round [face] becomes, where it is a ball parted here. */
    fun roundOf(face: Face): Round? = rolled.firstOrNull { it.round.face == face.name }?.round

    /** A [ball] with the round beyond each of its edges, the [small] ones and the rest. */
    private class Corner(val ball: Face, val centre: Vec3, val radius: Double, val small: List<Round>, val large: List<Round>)

    companion object {
        /** The balls beside [asked], which are resized to [radius], that not all of whose rounds are among them. */
        fun of(body: Body, asked: List<Round>, radius: Double, roundOf: (Face) -> Round?, tolerance: Tolerance): PartedBalls {
            val resized = asked.mapTo(LinkedHashSet()) { it.face }
            val balls = asked.flatMap { body.facesBeside(called(body, it.face)) }.distinctBy { it.name }.filter { roundOf(it) == null }
            return balls.mapNotNull { ball -> cornerOf(body, ball, tolerance, roundOf) { (it.face in resized) == (radius < it.radius) } }
                .fold(PartedBalls(body, emptyList())) { done, corner -> parted(done, corner, radius) ?: done }
        }

        private fun called(body: Body, name: FaceName): Face = checkNotNull(body.facesCalled(name).lastOrNull()) { "a round's face" }

        private fun cornerOf(
            body: Body,
            ball: Face,
            tolerance: Tolerance,
            roundOf: (Face) -> Round?,
            smaller: (Round) -> Boolean,
        ): Corner? {
            val sphere = BallAnew.sphereOf(ball)?.takeIf { ball.edges.size == BallAnew.SIDES } ?: return null
            val rounds = ball.edges.mapNotNull { edge ->
                body.facesOn(edge).firstOrNull { it !== ball && smoothAlong(edge, ball, it, tolerance) }?.let(roundOf)
            }.distinctBy { it.face }
            val alike = rounds.map { it.arc.convex }.distinct().size == 1
            val (small, large) = rounds.partition(smaller)
            return Corner(ball, sphere.frame.origin, sphere.radius, small, large)
                .takeIf { rounds.size == BallAnew.SIDES && alike && small.isNotEmpty() && large.isNotEmpty() }
        }

        private fun parted(done: PartedBalls, corner: Corner, radius: Double): PartedBalls? {
            val size = minOf(radius, corner.radius)
            val out = corner.ball.edges.fold(Vec3.ZERO) { sum, edge -> sum + (edge.midpoint - corner.centre) }.normalized()
            val near = corner.centre + out * (corner.radius - size)
            val turned = { sides: Pair<Set<FaceName>, Set<FaceName>> ->
                val arc = Arc(corner.radius, Swept.NO_SWEEP, corner.small.first().arc.convex)
                Rolled(Round(corner.ball.name, sides, arc, emptySet(), emptySet()), size, near)
            }
            if (corner.small.size == 1) {
                val (one, other) = corner.large.map { setOf(it.face) }
                return PartedBalls(done.body, done.rolled + turned(one to other))
            }
            return onItsWall(done.body, corner)?.let { (body, wall) ->
                PartedBalls(body, done.rolled + turned(setOf(corner.large.single().face) to setOf(wall)))
            }
        }

        /** [body] with the ball of [corner] touching the wall between its two smaller rounds along an edge, and that wall. */
        private fun onItsWall(body: Body, corner: Corner): Pair<Body, FaceName>? {
            val ball = called(body, corner.ball.name)
            val (one, other) = corner.small.map { called(body, it.face) }
            val at = ball.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
                .singleOrNull { vertex -> body.facesAt.getValue(vertex).let { one in it && other in it } }
            val wall = at?.let { body.facesAt.getValue(it) }?.singleOrNull { it !== ball && it !== one && it !== other }
            if (at == null || wall == null) return null
            val meeting = listOf(ball to other, other to wall, one to wall).mapNotNull { (a, b) ->
                body.edgesEnding(at).singleOrNull { edge -> body.facesOn(edge).let { a in it && b in it } }
            }
            return meeting.takeIf { it.size == BallAnew.SIDES }?.let { (section, rail, along) ->
                partedAt(body, at, Meeting(ball, other, wall, section, rail), away(along, at)) to wall.name
            }
        }

        /** The faces and edges at the ball's corner on [wall]: [section] where it runs into [round], [rail] where that touches the wall. */
        private class Meeting(val ball: Face, val round: Face, val wall: Face, val section: Edge, val rail: Edge)

        /** The way [edge] leaves [corner]. */
        private fun away(edge: Edge, corner: Vertex): Vec3 {
            val (t, way) = if (edge.startVertex === corner) edge.start to 1.0 else edge.end to -1.0
            return edge.curve.derivative(t).normalized() * way
        }

        /**
         * [body] with the ball's corner [at] parted there, the other small round leaving it the way [beside]. The edge
         * between the two runs across the corner on the side of the sharp corner, as the line the ball then touches the wall along does.
         */
        private fun partedAt(body: Body, at: Vertex, meeting: Meeting, beside: Vec3): Body = with(meeting) {
            val (cut, rest) = cutFrom(rail, at)
            val far = if (cut.startVertex === at) cut.endVertex else cut.startVertex
            val reach = at.position.distanceTo(far.position)
            val (from, to) = at.position - away(rail, at) * reach to at.position - beside * reach
            val ahead = Edge(Line(from, (to - from).normalized()), 0.0, from.distanceTo(to), at, far)
            val piece = if (cut.startVertex === at) ahead else Edge(Line(to, (from - to).normalized()), 0.0, from.distanceTo(to), far, at)
            val ends = listOf(section.startVertex, section.endVertex).map { if (it === at) far else it }
            val moved = Edge(section.curve, section.start, section.end, ends.first(), ends.last())
            val onWall = wall.loops.flatMap { it.coedges }.first { it.edge === rail }
            val changed = listOf(ball, round, wall).associateWith { face ->
                face.withLoops(
                    face.loops.map { loop ->
                        Loop(loop.coedges.flatMap { use -> changedUse(use, face, piece to rest, moved, onWall) })
                    },
                )
            }
            carriedBody(body, changed.mapValues { listOf(it.value) }, emptyList())
        }

        private fun Meeting.changedUse(use: Coedge, face: Face, pieces: Pair<Edge, Edge>, moved: Edge, onWall: Coedge): List<Coedge> =
            when {
                use.edge === rail && face === round -> listOf(Coedge(pieces.second, use.forward))
                use.edge === rail -> listOf(pieces.first, pieces.second).map { Coedge(it, use.forward) }.let { run ->
                    if (run.first().endVertex === run.last().startVertex) run else run.asReversed()
                }
                use.edge !== section -> listOf(use)
                face !== ball -> listOf(Coedge(moved, use.forward))
                // The ball's own way round meets the piece on the side its section ended at the corner.
                else -> listOf(Coedge(moved, use.forward), Coedge(pieces.first, !onWall.forward)).let { run ->
                    if (run.first().endVertex === run.last().startVertex) run else run.asReversed()
                }
            }
    }
}

/** This edge parted a little way from [corner]: the piece at the corner, and the rest. */
internal fun cutFrom(edge: Edge, corner: Vertex): Pair<Edge, Edge> {
    val fromStart = edge.startVertex === corner
    val rate = edge.curve.derivative(if (fromStart) edge.start else edge.end).length
    val step = minOf(LOOSEST_FIT / rate, abs(edge.end - edge.start) / 2.0)
    val t = if (fromStart) edge.start + step else edge.end - step
    val at = Vertex(edge.curve.point(t))
    val (low, high) = Edge(edge.curve, edge.start, t, edge.startVertex, at) to Edge(edge.curve, t, edge.end, at, edge.endVertex)
    return if (fromStart) low to high else high to low
}
