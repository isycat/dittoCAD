package dittocad.kernel.blend

import dittocad.kernel.blend.ChangingStep.Along
import dittocad.kernel.blend.ChangingStep.Cut
import dittocad.kernel.blend.ChangingStep.Laid
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.crossingsOf
import dittocad.kernel.topology.over
import kotlin.math.abs

/**
 * The rounds of a step that runs once round the body on more edges than one either side, its width changing along it:
 * a boss with rounded corners set in unevenly on its base. The faces beyond the convex edges run smoothly into each
 * other, and so do those beyond the concave ones. The concave edges' rounds are the ordinary ones, one to an edge.
 * Where the rounds have no room side by side the convex edges' round is laid on them as [ChangingStep] lays it along
 * one edge, stretch by stretch: a stretch ends where the ball comes to the next concave edge's round, or its contact
 * to the next face beyond the convex edges. Where they have room it is the ordinary round of each convex edge, and
 * the step's face is left between the two: the rounds turn from the one to the other where their contacts on that
 * face cross.
 *
 * Where the concave edges' rounds are larger than the step is wide all round they are held by the convex edges, each
 * concave edge's by one convex edge after another as the ring runs ([Part]), and the convex edges' round is laid on
 * them all the way round.
 */
internal class ChainStep(private val body: Body, private val between: Face, private val pieces: List<Piece>, private val how: How) {
    /** A convex edge [rim] with the face [outer] beyond it, and a concave edge [root] with the face [inner] beyond it. */
    class Piece(val rim: Edge, val outer: Face, val root: Edge, val inner: Face)

    /** The rounds' [sizes], the [name] their faces are called by, and what ends the build where the faces are too short. */
    class How(val sizes: ChangingStep.Sizes, val name: String, val tolerance: Tolerance, val refuse: () -> Nothing)

    /**
     * A piece of the convex edges' round on the face beyond convex edge [wall], everything said the way the ring runs:
     * its [contact] on that face, its other side, the [top], and the arcs across it where it [starts] and [ends],
     * each from the contact to the top.
     */
    class Round(val wall: Int, val laid: Laid, val contact: Along, val top: Along, val starts: Along, val ends: Along)

    /** Where two concave edges' rounds join: their [top] there, the [heel] on the faces beyond, and the arc [down] from the one to the other. */
    class Joint(val top: Vertex, val heel: Vertex, val down: Along)

    /** A place the rounds turn at, concave edge [root]'s ball [at] it, the convex ball on the face beyond convex edge [wall]: whether the rounds run together from there on, as the ring runs. */
    class Turn(val root: Int, val at: Double, val wall: Int, val enters: Boolean)

    /**
     * A part of concave edge [root]'s round, as the ring runs: the whole of it where it rests on the step's face, else
     * as far as it is held by convex edge [hold], its ball centred there from the one of [ends] to the other.
     */
    class Part(val root: Int, val hold: Int?, val ends: List<Vec3>)

    /** Where the convex ball is as the rounds run together: on the face beyond convex edge [k], on concave edge [m]'s round, that edge's ball at [s], the rounds [cut] across there. */
    private class Place(var k: Int, var m: Int, var s: Double, var cut: Cut)

    private val tolerance = how.tolerance

    private fun meets(edge: Edge, vertex: Vertex): Boolean = edge.startVertex === vertex || edge.endVertex === vertex

    /** The loop of the step's face made of just [edges], as it runs; null where there is none. */
    private fun loopOf(edges: List<Edge>): List<Coedge>? = between.loops.singleOrNull { loop ->
        loop.coedges.map { it.edge }.toSet() == edges.toSet() && loop.coedges.size == edges.size
    }?.coedges

    /** The edge that runs on from the end of [use] between [face] and [next], which meet smoothly along it; null where none does. */
    private fun seam(face: Face, next: Face, use: Coedge): Edge? {
        val seam = face.edges.singleOrNull { it !== use.edge && meets(it, use.endVertex) }?.takeIf { next in body.facesOn(it) }
        val at = use.endVertex.position
        return seam?.takeIf { (face.normalAt(at) cross next.normalAt(at)).length <= tolerance.angular }
    }

    /** The way [use] runs beside [at]. */
    private fun way(use: Coedge, at: Vec3): Vec3 = use.edge.curve.derivative(use.edge.parameterOf(at)) * (if (use.forward) 1.0 else -1.0)

    /** The body with both rounds; null where the step is not such a ring. */
    fun made(holdOutside: Boolean = false): Body? {
        val made = if (holdOutside) {
            val turn = ReversedStep(body, between)
            val parts = pieces.map { Piece(it.root, turn[it.inner], it.rim, turn[it.outer]) }
            val reversed = How(how.sizes.reversed(), how.name, tolerance, how.refuse)
            val other = ChainStep(turn.patch, turn[between], parts, reversed)
            val (replaced, appended) = other.changes() ?: return null
            turn.restored(turn.patch.faces.flatMap { replaced[it] ?: listOf(it) } + appended)
        } else {
            val (replaced, appended) = changes() ?: return null
            body.replacingFaces(replaced, appended)
        }
        if (BodyCheck.newFindings(made, listOf(body), tolerance.over(body)).isNotEmpty()) how.refuse()
        return made
    }

    private fun changes(): Pair<Map<Face, List<Face>>, List<Face>>? {
        val roots = loopOf(pieces.map { it.root })
        val rims = loopOf(pieces.map { it.rim })
        val ringed = between.loops.size == 2
        if (roots == null || rims == null || !ringed) return null
        return changes(roots, rims)
    }

    private fun changes(roots: List<Coedge>, rims: List<Coedge>): Pair<Map<Face, List<Face>>, List<Face>>? {
        // The convex edges in the order and the sense the concave ones run in: the two loops of a ring run opposite ways.
        val beside = roots.first().edge.midpoint.let { at ->
            rims.minBy { it.edge.distanceTo(at) }.let {
                (
                    way(it, at) dot
                        way(roots.first(), at)
                    ) >
                    0.0
            }
        }
        val ring = Ring(roots, if (beside) rims else rims.reversed().map { Coedge(it.edge, !it.forward) })
        val whole = (ring.outerSeams + ring.innerSeams).none { it == null } && ring.parts.isNotEmpty()
        val laid = Walk(ring).takeIf { whole }?.laid() ?: return null
        return ChainStepFaces(body, between, ring, how.name).of(laid)
    }

    /** The ring's edges as it runs, [roots] the concave ones and [rims] the convex, with the balls that roll along them. */
    inner class Ring(val roots: List<Coedge>, val rims: List<Coedge>) {
        val outers = rims.map { use -> pieces.first { it.rim === use.edge }.outer }
        val inners = roots.map { use -> pieces.first { it.root === use.edge }.inner }
        val outerSeams = rims.indices.map { seam(outers[it], outers[(it + 1) % rims.size], rims[it]) }
        val innerSeams = roots.indices.map { seam(inners[it], inners[(it + 1) % roots.size], roots[it]) }
        private val balls = mutableMapOf<Pair<Int, Int>, ChangingStep.Rolled>()

        /** The parts of the concave edges' rounds in the order the ring runs through them, from concave edge 0's start; none where they are not found. */
        val parts: List<Part> by lazy {
            if (how.sizes.rests) {
                roots.indices.map {
                    Part(it, null, emptyList())
                }
            } else {
                HeldParts(this, between, how.sizes.fill, tolerance).found().orEmpty()
            }
        }
        val fills by lazy { parts.indices.map { ball(parts[it].hold ?: 0, it).fill } }
        val spans by lazy { parts.indices.map(::span) }

        /** The parts of concave edge [root]'s round, as the ring runs. */
        fun partsOf(root: Int): List<Int> = parts.indices.filter { parts[it].root == root }

        /** The ball of concave edge [root] as convex edge [hold] holds it [beside] a place; null where it does not roll so. */
        fun held(root: Int, hold: Int, beside: Vec3): ChangingStep.Fill? = (
            outcomeOf {
                ChangingStep(body, ChangingStep.Sides(outers[hold], between, inners[root]), how.sizes, how.name, tolerance, how.refuse)
                    .on(roots[root].edge, rims[hold].edge, listOf(beside)).fill
            } as? Outcome.Done
            )?.value

        /** The ordinary round of each convex edge. */
        val ordinary by lazy {
            rims.map { RollingBall(it.edge, body.usesOf.getValue(it.edge), Section.Round(how.sizes.round), how.name, tolerance) }
        }

        /** The convex ball on the face beyond convex edge [k] as it lies on part [m] of the concave edges' rounds. */
        fun ball(k: Int, m: Int): ChangingStep.Rolled = balls.getOrPut(k to m) {
            val (root, hold) = parts[m].root to (parts[m].hold ?: k)
            ChangingStep(body, ChangingStep.Sides(outers[k], between, inners[root]), how.sizes, how.name, tolerance, how.refuse)
                .on(roots[root].edge, rims[hold].edge, parts[m].ends)
        }

        /** [s] of concave edge [m]'s ball's path, counted on the turn of that path its ball is on at [by]. */
        fun near(m: Int, s: Double, by: Double): Double = fills[m].path.period?.let { wrapped(s, by - it / 2, it) } ?: s

        /** Where concave edge [m]'s ball is at that edge's start and at its end, as the ring runs. */
        private fun span(m: Int): Pair<Double, Double> {
            val (path, root) = fills[m].path to roots[parts[m].root]
            if (parts[m].hold != null) return parts[m].ends.map(path::parameter).let { (from, to) -> from to near(m, to, from) }
            val from = path.parameter(root.startVertex.position)
            val middle = near(m, path.parameter(root.edge.midpoint), from)
            return from to near(m, path.parameter(root.endVertex.position), middle)
        }

        /** Whether the ring runs the way concave edge [m]'s ball's path does. */
        fun rising(m: Int): Boolean = spans[m].first < spans[m].second

        /**
         * How far the convex ball's contact on the face beyond convex edge [k] lies past the end of the face beyond
         * convex edge [seam], as the ring runs, concave edge [m]'s ball at [s].
         */
        fun past(k: Int, m: Int, s: Double, seam: Int = k): Double {
            val edge = outerSeams[seam] ?: return -Double.MAX_VALUE
            // Far enough past that face the ball no longer lies on it and the other round at all. The ball's centre lies as
            // far past the face's end as its contact does, and is there past a face that is not run on: the nearest
            // place of a spline face to a centre past its border is on that border, never past it.
            val foot = (outcomeOf { ball(k, m).cut(s).centre } as? Outcome.Done)?.value ?: return how.sizes.round + how.sizes.fill
            // Beside the convex edge short of its end the ball is that far short of the face's end: measured across the
            // face's end alone, a ball far round a curved face from it, where that face has turned, read as at it.
            val short = rims[seam].let { it.edge.curve.point(it.edge.parameterOf(foot)).distanceTo(it.endVertex.position) }
            if (short > tolerance.linear) return -short
            val at = edge.curve.parameter(foot)
            val on = edge.curve.point(at)
            val out = outers[seam].surface.let { it.normal(it.parameters(on)) }
            val across = (edge.curve.derivative(at) cross out).normalized()
            val along = rims[seam].let {
                it.edge.curve.derivative(it.edge.parameterOf(it.endVertex.position)) *
                    (if (it.forward) 1.0 else -1.0)
            }
            return ((foot - on) dot across) * (if ((across dot along) > 0.0) 1.0 else -1.0)
        }

        /** Whether the convex ball on the face beyond convex edge [k] lies beside that edge short of both its ends, concave edge [m]'s ball at [s]. */
        private fun beside(k: Int, m: Int, s: Double): Boolean {
            val centre = (outcomeOf { ball(k, m).cut(s).centre } as? Outcome.Done)?.value ?: return false
            val near = rims[k].edge.let { it.curve.point(it.parameterOf(centre)) }
            return listOf(rims[k].startVertex, rims[k].endVertex).all { it.position.distanceTo(near) > tolerance.linear }
        }

        /** Where between [s] and [to] of concave edge [m]'s path the convex ball's contact leaves the face beyond convex edge [k]; null where it does not. */
        fun leaving(k: Int, m: Int, s: Double, to: Double): Double? {
            val path = fills[m].path
            val (low, high) = minOf(s, to) to maxOf(s, to)
            val speed = path.derivative(s).length
            val clear = { at: Double -> listOf(s, to).all { abs(at - it) * speed > tolerance.linear } }
            return crossingsOf(Edge(path, low, high, Vertex(path.point(low)), Vertex(path.point(high)))) { past(k, m, path.parameter(it)) }
                .filter(clear).minByOrNull { abs(it - s) }
        }

        /** The face beyond a convex edge that the convex ball's contact lies on, concave edge 0's ball at its start. */
        fun firstWall(): Int {
            val nearest = rims.indices.minBy { rims[it].edge.distanceTo(roots[0].startVertex.position) }
            return if (past(nearest, 0, spans[0].first) > -tolerance.linear) (nearest + 1) % rims.size else nearest
        }

        /** Whether the rounds run together onward from the turn at [s] of concave edge [m]'s path, as the ring runs: the concave round's contact heads for the face beyond convex edge [k] there. */
        private fun enters(k: Int, m: Int, s: Double): Boolean {
            val (path, floor) = fills[m].path to (fills[m].floor ?: return false)
            val at = floor.parameter(path.point(s))
            val runs = floor.derivative(at) * (if (((floor.derivative(at) dot path.derivative(s)) > 0.0) == rising(m)) 1.0 else -1.0)
            val under = floor.point(at).let { it - between.normalAt(it) * how.sizes.round }
            return (outers[k].surface.gradient(under) dot runs) * (if (outers[k].forward) 1.0 else -1.0) > 0.0
        }

        /** The places the rounds turn at, as the ring runs. */
        fun turns(): List<Turn> = parts.indices.flatMap { m ->
            val (path, floor) = fills[m].path to (fills[m].floor ?: return@flatMap emptyList())
            val (from, to) = spans[m]
            val a = floor.parameter(path.point(from))
            val wrap = { t: Double, by: Double -> floor.period?.let { wrapped(t, by - it / 2, it) } ?: t }
            val b = wrap(floor.parameter(path.point(to)), wrap(floor.parameter(path.point((from + to) / 2)), a))
            val along = Edge(floor, minOf(a, b), maxOf(a, b), Vertex(floor.point(minOf(a, b))), Vertex(floor.point(maxOf(a, b))))
            rims.indices.flatMap { k ->
                val before = (k + rims.size - 1) % rims.size
                ball(k, m).turns(along).map { near(m, it, (from + to) / 2) }
                    .filter { past(k, m, it) <= tolerance.linear && (beside(k, m, it) || past(k, m, it, before) >= -tolerance.linear) }
                    .map { Turn(m, it, k, enters(k, m, it)) }
            }
        }.sortedWith(compareBy({ it.root }, { abs(it.at - spans[it.root].first) }))
    }

    /** What the rounds are made of round the ring, everything said the way the ring runs. */
    class Laying(
        /** The pieces of the convex edges' round. */
        val rounds: List<Round>,
        /** The edges of each concave edge's round that lie away from that edge. */
        val tops: List<List<Along>>,
        /** The join after each concave edge. */
        val joints: List<Joint>,
        /** Where the convex edges' round leaves the face beyond each convex edge, on that face. */
        val feet: List<Vertex>,
        /** The loop round each piece left of the step's face. */
        val floors: List<List<Coedge>>,
    )

    /** The rounds laid round [ring]: where they run together, and where they lie side by side. */
    private inner class Walk(private val ring: Ring) {
        private val rounds = mutableListOf<Round>()
        private val tops = ring.parts.map { mutableListOf<Along>() }
        private val joints = arrayOfNulls<Joint>(ring.parts.size)
        private val feet = arrayOfNulls<Vertex>(ring.rims.size)
        private val floors = mutableListOf<List<Coedge>>()
        private val cuts = mutableMapOf<Turn, Cut>()

        private fun cut(turn: Turn): Cut = cuts.getOrPut(turn) { ring.ball(turn.wall, turn.root).cut(turn.at) }

        fun laid(): Laying? {
            val turns = ring.turns()
            val first = turns.indexOfFirst { it.enters }
            val order = if (first < 0) turns else turns.drop(first) + turns.take(first)
            // The rounds turn to run together and to lie side by side by turns.
            val ordered = order.withIndex().all { (index, turn) -> turn.enters == (index % 2 == 0) } && order.size % 2 == 0
            if (!ordered) return null
            // Each stretch they run together is laid, then the one they lie side by side: all of them, or none where one cannot be.
            val rode = if (order.isEmpty()) {
                ride(null, null)
            } else {
                order.chunked(2).withIndex().all { (index, pair) ->
                    ride(pair[0], pair[1]).also { if (it) rest(pair[1], order[(2 * index + 2) % order.size]) }
                }
            }
            val all = rode && joints.filterNotNull().size == joints.size && feet.filterNotNull().size == feet.size
            return if (all) Laying(rounds, tops, joints.filterNotNull(), feet.filterNotNull(), floors) else null
        }

        /** The join after concave edge [m], its round's [top] there. */
        private fun joint(m: Int, top: Vertex) {
            val centre = ring.fills[m].path.point(ring.spans[m].second)
            val heel = Vertex(ring.fills[m].contact.let { it.point(it.parameter(centre)) })
            joints[m] = Joint(top, heel, Along(arc(centre, top, heel, how.sizes.fill), true))
        }

        /** The stretch laid on concave edge [m]'s round on the face beyond convex edge [k], between [from] and [to]. */
        private fun stretch(k: Int, m: Int, from: Cut, to: Cut) {
            val stretch = if (from.at < to.at) ring.ball(k, m).laid(from, to) else ring.ball(k, m).laid(to, from)
            val up = ring.rising(m)
            val said = { along: Along -> Along(along.edge, along.up == up) }
            val (starts, ends) = if (up) stretch.low.across to stretch.high.across else stretch.high.across to stretch.low.across
            rounds += Round(k, stretch.round, said(stretch.contact), said(stretch.top), starts, ends)
            tops[m] += said(stretch.top)
        }

        /** Whether the rounds, run together as far as [at], come to the turn [turn] before that concave edge's end and the next face. */
        private fun ends(turn: Turn, at: Place): Boolean =
            turn.root == at.m && turn.wall == at.k && (turn.at - at.s) * (if (ring.rising(at.m)) 1.0 else -1.0) > 0.0

        /**
         * The stretch from [at] on to the first of these: where the ball's contact leaves its face, the turn [last],
         * and the concave edge's end, there the cut [closing] the ring where one does. Moves [at] there, and tells
         * whether the contact left its face before the others.
         */
        private fun onward(at: Place, last: Turn?, closing: Cut?): Boolean {
            val to = ring.spans[at.m].second
            val leaves = ring.leaving(at.k, at.m, at.s, last?.at ?: to)
            val end = when {
                leaves != null -> ring.ball(at.k, at.m).cut(leaves)
                last != null -> cut(last)
                else -> closing?.at(to) ?: ring.ball(at.k, at.m).cut(to)
            }
            stretch(at.k, at.m, at.cut, end)
            // At a concave edge's end the contact may come to the next face in the same place.
            if (leaves != null || (last == null && ring.past(at.k, at.m, to) > -tolerance.linear)) {
                feet[at.k] = end.foot
                at.k = (at.k + 1) % ring.rims.size
            }
            at.cut = end
            at.s = leaves ?: at.s
            return leaves != null
        }

        /**
         * The rounds run together from the turn [from] to the turn [until], or all round the ring; false where their
         * contact is found to leave face after face without end, which such a ring's does not.
         */
        private fun ride(from: Turn?, until: Turn?): Boolean {
            val wall = from?.wall ?: ring.firstWall()
            val start = from?.at ?: ring.spans[0].first
            val at = Place(wall, from?.root ?: 0, start, from?.let(::cut) ?: ring.ball(wall, 0).cut(start))
            val first = at.cut
            var left = ring.parts.size
            val before = rounds.size
            while (true) {
                // Once round the ring the rounds end a stretch at each face's end and each concave edge's, and no more.
                if (rounds.size - before > ring.rims.size + ring.parts.size) return false
                val last = until?.takeIf { ends(it, at) }
                if (onward(at, last, first.takeIf { until == null && left == 1 })) continue
                if (last != null) return true
                joint(at.m, at.cut.touch)
                left--
                if (until == null && left == 0) return true
                at.m = (at.m + 1) % ring.parts.size
                at.s = ring.spans[at.m].first
                at.cut = at.cut.at(at.s)
            }
        }

        /** The rounds side by side from the turn [from] to the turn [until]: the ordinary round of each convex edge, and the step's face left between. */
        private fun rest(from: Turn, until: Turn) {
            val (starts, ends) = cut(from) to cut(until)
            val beside = mutableListOf<Along>()
            var k = from.wall
            var at = Triple(starts.foot, starts.touch, starts.across)
            // The same face beyond both turns: one piece where the second lies on along it, else once round the ring.
            val rim = ring.rims[k]
            var whole = k != until.wall ||
                (rim.edge.parameterOf(ends.foot.position) - rim.edge.parameterOf(starts.foot.position)) * (if (rim.forward) 1.0 else -1.0) <
                0.0
            while (true) {
                val ball = ring.ordinary[k]
                val (onWall, onFloor) = ball.contactOn(ring.outers[k]) to ball.contactOn(between)
                val last = k == until.wall && !whole
                val to = if (last) {
                    Triple(ends.foot, ends.touch, ends.across)
                } else {
                    val centre = ball.path.point(ball.path.parameter(ring.rims[k].endVertex.position))
                    val (foot, top) = listOf(onWall, onFloor).map { Vertex(it.point(it.parameter(centre))) }
                    feet[k] = foot
                    Triple(foot, top, Along(arc(centre, foot, top, how.sizes.round), true))
                }
                val top = shortWay(onFloor, at.second, to.second)
                rounds += Round(k, Laid(ball.surface, ball.path), shortWay(onWall, at.first, to.first), top, at.third, to.third)
                beside += top
                if (last) break
                at = to
                k = (k + 1) % ring.rims.size
                whole = false
            }
            floors += beside.reversed().map { use(it, false) } + under(from, until, starts.touch, ends.touch).map { use(it, true) }
        }

        /** The concave edges' rounds' contacts on the step's face from the turn [from], at [starts], to the turn [until], at [ends]. */
        private fun under(from: Turn, until: Turn, starts: Vertex, ends: Vertex): List<Along> {
            val made = mutableListOf<Along>()
            var m = from.root
            var at = starts
            var whole = m != until.root || (until.at - from.at) * (if (ring.rising(m)) 1.0 else -1.0) < 0.0
            while (true) {
                val fill = ring.fills[m]
                val floor = fill.floor ?: how.refuse()
                val last = m == until.root && !whole
                val to = if (last) {
                    ends
                } else {
                    Vertex(floor.point(floor.parameter(fill.path.point(ring.spans[m].second)))).also {
                        joint(m, it)
                    }
                }
                made += shortWay(floor, at, to).also { tops[m] += it }
                if (last) return made
                at = to
                m = (m + 1) % ring.parts.size
                whole = false
            }
        }
    }
}
