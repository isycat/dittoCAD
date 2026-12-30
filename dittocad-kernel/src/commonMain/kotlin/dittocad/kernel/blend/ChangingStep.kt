package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curvature
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.hessian
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.crossingsOf
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// Seen from the other side of the step, the outside round is the one the second ball rolls on.
internal class ReversedStep(private val body: Body, between: Face) {
    private val reversed = (listOf(between) + between.edges.flatMap(body::facesOn)).distinct().associateWith(::reverse)
    val patch = Body(reversed.values.toList())

    operator fun get(face: Face): Face = reversed.getValue(face)

    private fun reverse(face: Face) = Face(face.surface, !face.forward, face.loops.map(Loop::reversed), face.name, face.origins)

    fun restored(faces: List<Face>): Body = carriedBody(body, reversed.keys.associateWith { emptyList() }, faces.map(::reverse))
}

/**
 * The rounds on both edges of a step whose width changes along it, as between a shaft and a boss off its middle, or
 * along a step that tapers: laid at every place along the step as [StepSection] lays them across it. The step runs
 * once round the body, each edge a closed one, or from one face across it to another, each edge one edge between
 * them.
 *
 * The round of the concave edge is the ball rolled along that edge, on the step's face where it has room there, or
 * over the convex edge where it has none anywhere ([OverRoll]). The round of the convex edge is, where the two have no
 * room side by side, the ball that touches the face beyond that edge and the first ball: its centre is found at each
 * place of the first's path, as far from that centre as the two radii together, and its surface is the pipe along
 * those centres; the rounds touch there along the line between their centres, and nothing of the step's face is left.
 * Where they have room side by side, each is the ordinary round of its edge, the step's face left between their
 * contacts on it: it ends in a point where the rounds begin to pass each other.
 *
 * [refuse] ends the build where the faces beside the step are too short for the rounds.
 */
internal class ChangingStep(
    private val body: Body,
    private val sides: Sides,
    private val sizes: Sizes,
    private val name: String,
    private val tolerance: Tolerance,
    private val refuse: () -> Nothing,
) {
    /** The face beyond the step's convex edge, the step's own face, and the face beyond its concave edge. */
    class Sides(val outer: Face, val between: Face, val inner: Face, val reversed: Boolean = false)

    /** The radius of the convex edge's round and of the concave edge's, and whether that one [rests] on the step's face. */
    class Sizes(val round: Double, val fill: Double, val rests: Boolean) {
        fun reversed() = Sizes(fill, round, rests)
    }

    /**
     * The ball of the concave edge: its centres' path, its surface, where it touches the face beyond that edge, and
     * where it touches the step's [floor], none for a ball that rests on the convex edge.
     */
    class Fill(val path: Curve, val surface: Surface, val contact: Curve, val floor: Curve?)

    /** A place along the first ball's path, [at], where the rounds are parted across or come to their end. */
    sealed interface Mark {
        val at: Double
    }

    /**
     * The rounds cut across: the second ball's [centre] there, its [foot] on its face, where the two [touch], and the
     * arc [across] the second round between those.
     */
    class Cut(override val at: Double, val centre: Vec3, val foot: Vertex, val touch: Vertex, val across: Along) : Mark {
        /** This cut, said at [s] of a path that comes to the same place there. */
        fun at(s: Double): Cut = Cut(s, centre, foot, touch, across)
    }

    /** An end of one of the step's edges, and the edge that runs on from it between the face beyond that edge and the face across the step. */
    class Corner(val vertex: Vertex, val edge: Edge)

    /**
     * An end of the step at [face], across it along [edge] from the convex edge's end [rim] to the concave one's
     * [root]: the first ball's path is [near] there, and is looked along as far as [at] for where the rounds reach the face.
     */
    class Open(override val at: Double, val near: Double, val face: Face, val edge: Edge, val rim: Corner, val root: Corner) : Mark

    /** An edge along or across the step, and whether it runs the way it is said to: along the first ball's path, or away from the convex edge. */
    class Along(val edge: Edge, val up: Boolean)

    /**
     * Where a stretch of the convex edge's round stops at [mark]: its [foot] on its face, where it leaves off on its
     * other side, [touch], the edge [across] it between them, and where the other round leaves off on the step's
     * face, [rest]: the same place where the rounds touch.
     */
    class Stop(val mark: Mark, val foot: Vertex, val touch: Vertex, val rest: Vertex, val across: Along)

    /** A round as it is laid: its [surface] and its ball's centres, the [spine]. */
    class Laid(val surface: Surface, val spine: Curve)

    /**
     * A stretch of the convex edge's round between two stops: the [round] itself, its [contact] on its face, and its
     * other side, the [top]: the line the rounds touch along, or its contact on the step's face where that is left,
     * the other round's contact there then the [rest].
     */
    class Stretch(val low: Stop, val high: Stop, val round: Laid, val contact: Along, val top: Along, val rest: Along?)

    private val far = sizes.round + sizes.fill

    private val convex: Edge? = sides.between.edges.singleOrNull { sides.outer in body.facesOn(it) }
    private val concave: Edge? = sides.between.edges.singleOrNull { sides.inner in body.facesOn(it) }

    /** The body with both rounds along the step; null where the step is neither once round the body nor from one face across it to another. */
    fun made(holdOutside: Boolean = false): Body? {
        val made = if (holdOutside) {
            val turn = ReversedStep(body, sides.between)
            val swapped = Sides(turn[sides.inner], turn[sides.between], turn[sides.outer], reversed = true)
            val other = ChangingStep(turn.patch, swapped, sizes.reversed(), name, tolerance, refuse)
            val (replaced, appended) = other.changes() ?: return null
            turn.restored(turn.patch.faces.flatMap { replaced[it] ?: listOf(it) } + appended)
        } else {
            val (replaced, appended) = changes() ?: return null
            body.replacingFaces(replaced, appended)
        }
        if (BodyCheck.newFindings(made, listOf(body), tolerance.over(body)).isNotEmpty()) refuse()
        if (listOf(sides.outer, sides.inner).any { leaves(made, it) }) refuse()
        return made
    }

    private fun changes(): Pair<Map<Face, List<Face>>, List<Face>>? {
        val (rim, root) = (convex ?: return null) to (concave ?: return null)
        // The first round's path is worked out past the step's ends as far as the rounds may reach there, to find how
        // far they do, and then only that far: a path much longer than the step is a spine much longer than its round.
        val widest = fill(root, rim, pastEnds(rim))
        val fill = if (sizes.rests || rim.isClosed) {
            widest
        } else {
            val ends = along(widest, rim, root, Rolled(widest, rim)).orEmpty().filterIsInstance<Open>()
            fill(root, rim, ends.maxOfOrNull { abs(it.at - it.near) * widest.path.derivative(it.near).length } ?: 0.0)
        }
        val rolled = Rolled(fill, rim)
        val marks = (if (rim.isClosed) round(fill, rim, root, rolled) else along(fill, rim, root, rolled)) ?: return null
        val stretches = marks.zipWithNext(rolled::stretch)
        return ChangingStepFaces(body, sides, fill, name, tolerance, refuse).of(rim, root, stretches)
    }

    /**
     * Whether a round's contact on [side]'s face of [made] runs out of that face: across an edge of it the contact does
     * not end on, where it comes to the surface of the face beyond that edge. A ball too large for the face rolls on
     * past its border there, on its surface run on, and nothing else of the solid made says so.
     */
    private fun leaves(made: Body, side: Face): Boolean {
        val face = made.faceCalled(side.name) ?: return false
        val within = tolerance.over(body).linear
        val (contacts, others) = face.edges.partition { edge -> made.facesOn(edge).any { body.faceCalled(it.name) == null } }
        return contacts.any { contact ->
            others.any { other ->
                val beyond = made.facesOn(other).singleOrNull { it !== face }
                beyond != null && crossingsOf(contact) { outside(beyond, it) }.map(contact.curve::point).any { at ->
                    listOf(contact.startVertex, contact.endVertex).none { it.position.distanceTo(at) <= within } &&
                        other.curve.point(other.parameterOf(at)).distanceTo(at) <= within
                }
            }
        }
    }

    /** The convex edge [rim]'s ball as it lies on the round of the concave edge [root]. */
    fun on(root: Edge, rim: Edge, beside: List<Vec3> = emptyList()): Rolled = Rolled(fill(root, rim, beside = beside), rim)

    private fun fill(root: Edge, rim: Edge, past: Double = 0.0, beside: List<Vec3> = emptyList()): Fill {
        val annular = root.isClosed && rim.isClosed && sides.between.surface is Plane
        if (sides.reversed && !sizes.rests && annular) {
            val down = sides.between.normalAt(root.midpoint)
            offsetShelf(root to rim, sides.inner, down, sizes.fill, tolerance)?.let { return it }
        }
        val uses = body.usesOf.getValue(root)
        return if (sizes.rests) {
            RollingBall(root, uses, Section.Round(sizes.fill), name, tolerance).let {
                Fill(it.path, it.surface, it.contactOn(sides.inner), it.contactOn(sides.between))
            }
        } else {
            OverRoll(root, uses, Over(sides.inner, sides.between, rim), sizes.fill, tolerance, past, beside).let {
                Fill(it.path, Pipe(it.path, sizes.fill, sides.inner.surface, -PI), it.floorContact, null)
            }
        }
    }

    /** The furthest the rounds may reach past an end of [rim], the step's convex edge: as far as they are wide and the step is there. */
    private fun pastEnds(rim: Edge): Double = sides.between.edges.filter { it !== rim }.maxOfOrNull { across ->
        val ends = across.startVertex === rim.startVertex || across.endVertex === rim.startVertex ||
            across.startVertex === rim.endVertex || across.endVertex === rim.endVertex
        if (ends && !rim.isClosed) far + across.startVertex.position.distanceTo(across.endVertex.position) else 0.0
    } ?: 0.0

    /** The marks of a step once round the body, from one round again to it; null where it is no such step. */
    private fun round(fill: Fill, rim: Edge, root: Edge, rolled: Rolled): List<Mark>? {
        if (!root.isClosed || sides.between.edges.size != 2) return null
        val period = fill.path.period ?: return null
        val start = fill.path.parameter(rim.startVertex.position)
        val turns = fill.floor?.let { closedLike(it, root) }?.let { turns(fill, it) }.orEmpty().map { wrapped(it, start, period) }.sorted()
        // With no room anywhere the rounds are cut across at two places all the same: a fitted spine does not close.
        val cuts = turns.ifEmpty { listOf(start, start + period / 2) }.map(rolled::cut)
        return cuts + cuts.first().let { it.at(it.at + period) }
    }

    /** The marks of a step from one face across it to another, from end to end; null where it is no such step. */
    private fun along(fill: Fill, rim: Edge, root: Edge, rolled: Rolled): List<Mark>? {
        val ends = listOf(rim.startVertex, rim.endVertex).map { open(fill, rim, root, it) ?: return null }.sortedBy { it.near }
        if (root.isClosed || sides.between.edges.toSet() != setOf(rim, root) + ends.map { it.edge }) return null
        // The rounds reach the face across an end as far along as the furthest place of their section lies short of it
        // there, found a step at a time, and no further than they are wide and the step is there.
        val reach = { end: Open, way: Double ->
            val moves = fill.path.derivative(end.near)
            val square = abs(moves.normalized() dot end.face.normalAt(end.rim.vertex.position)) * moves.length
            val most = (far + end.rim.vertex.position.distanceTo(end.root.vertex.position)) / moves.length
            val riding = fill.floor?.let { room(it.point(it.parameter(fill.path.point(end.near)))) <= 0.0 } ?: true
            generateSequence(end.near) { s ->
                val short = rolled.shortOf(end.face, s, riding)
                (s + way * short / square).takeIf { short > tolerance.linear && square > 0.0 && abs(it - end.near) <= most }
            }.last()
        }
        val (low, high) = ends[0].let { Open(reach(it, -1.0), it.near, it.face, it.edge, it.rim, it.root) } to
            ends[1].let { Open(reach(it, 1.0), it.near, it.face, it.edge, it.rim, it.root) }
        val floor = fill.floor?.let { curve ->
            val (from, to) = listOf(low.at, high.at).map { curve.parameter(fill.path.point(it)) }.sorted()
            Edge(curve, from, to, Vertex(curve.point(from)), Vertex(curve.point(to)))
        }
        // A turn at or past the face across an end leaves nothing beyond it to build.
        val inside = { p: Vec3 -> ends.all { fromEnd(it.face, p) > tolerance.linear } }
        val turns = floor?.let { turns(fill, it) }.orEmpty().sorted().map(rolled::cut)
            .filter { inside(it.foot.position) && inside(it.touch.position) }
        return listOf(low) + turns + high
    }

    /** The step's end at [at], an end of its convex edge [rim]; null where it does not end there at one face across it. */
    private fun open(fill: Fill, rim: Edge, root: Edge, at: Vertex): Open? {
        val meets = { edge: Edge, vertex: Vertex -> edge.startVertex === vertex || edge.endVertex === vertex }
        val edge = sides.between.edges.singleOrNull { it !== rim && it !== root && meets(it, at) }
        val face = edge?.let { across -> body.facesOn(across).singleOrNull { it !== sides.between } }
        if (edge == null || face == null) return null
        val other = if (edge.startVertex === at) edge.endVertex else edge.startVertex
        val on = { side: Face, along: Edge, vertex: Vertex ->
            side.edges.singleOrNull { it !== along && meets(it, vertex) && face in body.facesOn(it) }?.let { Corner(vertex, it) }
        }
        val (outer, inner) = on(sides.outer, rim, at) to on(sides.inner, root, other)
        if (outer == null || inner == null || !meets(root, other)) return null
        val near = fill.path.parameter(other.position)
        return Open(near, near, face, edge, outer, inner)
    }

    /**
     * How much room the convex edge's ordinary round has left on the step's face at [at], a point of that face: how far
     * a ball of its radius under the face there stands clear of the face beyond the convex edge. Less than none where
     * the round's contact on the step's face would lie short of [at].
     */
    private fun room(at: Vec3): Double = -outside(sides.outer, at - sides.between.normalAt(at) * sizes.round) - sizes.round

    /** How far [p] lies outside the solid from [face]'s surface. */
    private fun outside(face: Face, p: Vec3): Double = face.surface.signedDistance(p) * (if (face.forward) 1.0 else -1.0)

    private fun fromEnd(face: Face, p: Vec3): Double = if (sides.reversed) outside(face, p) else -outside(face, p)

    /**
     * Where along the first ball's path the rounds begin or cease to have room side by side on the step's face: where
     * the first ball's contact on that face, [along], runs out of the room the other round leaves.
     */
    private fun turns(fill: Fill, along: Edge, least: Double = 0.0): List<Double> = crossingsOf(along) { room(it) - least }.map { t ->
        val at = along.curve.point(t)
        fill.path.parameter(at + sides.between.normalAt(at) * sizes.fill)
    }

    /** The convex edge's ball where the concave one's, [fill], has its centre at each place of its path. */
    inner class Rolled(val fill: Fill, private val rim: Edge) {
        private val path = fill.path
        private val wall = sides.outer.surface
        private val share = sizes.fill / far
        private val offset: Surface = wall.offset(-sizes.round * (if (sides.outer.forward) 1.0 else -1.0))
        private val known = mutableMapOf<Double, Pair<Vec3, Vec3>>()
        private val ordinary by lazy { RollingBall(rim, body.usesOf.getValue(rim), Section.Round(sizes.round), name, tolerance) }

        /** The ball's centre where the first's is at [s] of its path, and how it moves as [s] does. */
        private fun centre(s: Double): Pair<Vec3, Vec3> = known.getOrPut(s) {
            val first = path.point(s)
            val moves = path.derivative(s)
            val along = moves.normalized()
            // Every centre as far as both radii from the first ball's lies on a ring about it, square to its path.
            val u = (guess(first) - first).let { it - along * (it dot along) }.normalized()
            val w = along cross u
            val onRing = { a: Double -> first + (u * cos(a) + w * sin(a)) * far }
            val turning = { a: Double -> (w * cos(a) - u * sin(a)) * far }
            val angle = newton(
                0.0,
                { a -> offset.signedDistance(onRing(a)) },
                { a -> offset.normal(offset.parameters(onRing(a))) dot turning(a) },
                tolerance,
            ) ?: refuse()
            val centre = onRing(angle)
            val between = centre - first
            val way = between cross offset.normal(offset.parameters(centre))
            val rate = way dot along
            if (abs(rate) <= tolerance.angular) refuse()
            centre to way * (moves.length * (1.0 - (between dot path.curvature(s))) / rate)
        }

        /**
         * About where the ball's centre is for the first ball at [first]: down the face beyond the convex edge from
         * that edge, its radius inside it, as far from [first] as both radii.
         */
        private fun guess(first: Vec3): Vec3 {
            // Past an end of the convex edge its curve runs on, and the nearest place of it lies out there too.
            val at = rim.curve.parameter(first).let { near ->
                newton(
                    near,
                    { t -> (rim.curve.point(t) - first) dot rim.curve.derivative(t).normalized() },
                    { t -> rim.curve.derivative(t).length * (1.0 + ((rim.curve.point(t) - first) dot rim.curve.curvature(t))) },
                    tolerance,
                ) ?: near
            }
            val edge = rim.curve.point(at)
            val out = sides.outer.normalAt(edge)
            val square = rim.curve.derivative(at) cross out
            // So far past the edge's end that its curve run on has no nearest place there the ball is not on this face at all.
            if (square.length <= tolerance.linear) refuse()
            val down = square.normalized().let {
                if ((it dot sides.between.normalAt(edge)) >
                    0.0
                ) {
                    -it
                } else {
                    it
                }
            }
            val from = edge - out * sizes.round - first
            val half = from dot down
            val under = half * half - (from dot from) + far * far
            if (under < 0.0) refuse()
            return first + from + down * (sqrt(under) - half)
        }

        private fun touch(s: Double): Vec3 = path.point(s).let { it + (centre(s).first - it) * share }

        /**
         * How far short of [face], an end of the step, the rounds' section lies where the first ball is at [s] of its
         * path: the furthest inside it of the places their surfaces run between there, the ball's own where it is
         * [riding] the first round.
         */
        fun shortOf(face: Face, s: Double, riding: Boolean): Double {
            val first = path.point(s)
            val between = { centre: Vec3, a: Vec3, b: Vec3, size: Double -> centre + ((a - centre) + (b - centre)).normalized() * size }
            val heel = fill.contact.let { it.point(it.parameter(first)) }
            val rest = fill.floor?.let { it.point(it.parameter(first)) }
            val own = listOfNotNull(heel, rest, rest?.let { between(first, heel, it, sizes.fill) })
            val ridden = if (riding) {
                val (centre, top) = centre(s).first to touch(s)
                foot(s).let { listOf(it, top, between(centre, it, top, sizes.round), between(first, heel, top, sizes.fill)) }
            } else {
                emptyList()
            }
            return (own + ridden).maxOf { fromEnd(face, it) }
        }

        private fun touching(s: Double): Vec3 = path.derivative(s).let { it + (centre(s).second - it) * share }

        /**
         * Where along the first ball's path the rounds begin or cease to have room side by side, by its contact [along]
         * the step's face: room within the resolution is none, as where the rounds touch all along a stretch.
         */
        fun turns(along: Edge): List<Double> = turns(fill, along, tolerance.linear / 2)

        /** The ball laid on the other round from [from] to [to], whatever room the rounds have there. */
        fun laid(from: Cut, to: Cut): Stretch = riding(from, to)

        /** The ball's contact on the face beyond the convex edge where the first ball is at [s] of its path. */
        fun foot(s: Double): Vec3 = centre(s).first.let { wall.point(wall.parameters(it)) }

        fun cut(s: Double): Cut {
            val centre = centre(s).first
            val (foot, touch) = Vertex(foot(s)) to Vertex(touch(s))
            return Cut(s, centre, foot, touch, Along(arc(centre, foot, touch, sizes.round), true))
        }

        private fun stop(cut: Cut): Stop = Stop(cut, cut.foot, cut.touch, cut.touch, cut.across)

        /** The round from [from] to [to]: the ordinary one where both rounds have room on the step's face midway, else the ball on the other round. */
        fun stretch(from: Mark, to: Mark): Stretch {
            val floor = fill.floor
            val middle = floor?.let { it.point(it.parameter(path.point((from.at + to.at) / 2))) }
            return if (floor != null && middle != null && room(middle) > 0.0) resting(from, to, floor, middle) else riding(from, to)
        }

        private fun riding(from: Mark, to: Mark): Stretch {
            // The ball's contact on the face beyond the convex edge: its centre's foot there, moving as that foot does.
            val foot = { s: Double -> centre(s).first.let { it - wall.gradient(it) * wall.signedDistance(it) } }
            val footing = { s: Double ->
                val (at, moves) = centre(s)
                val out = wall.gradient(at)
                moves - out * (out dot moves) - wall.hessian(at) * moves * wall.signedDistance(at)
            }
            // The contact and the line the rounds touch along lie on the pipe along the fitted spine: all share the resolution.
            val (spine, touch, contact) = hermitesThrough(
                listOf({ s: Double -> centre(s).first } to { s: Double -> centre(s).second }, ::touch to ::touching, foot to footing),
                from.at,
                to.at,
                tolerance.linear / 2,
            )
            val surface = Pipe(spine, sizes.round, wall, -PI)
            // Each stop with where the contact and the line the rounds touch along come to it, both run as the path is.
            val stops = listOf(from, to).map { mark ->
                when (mark) {
                    is Cut -> Triple(mark.at, mark.at, stop(mark))
                    is Open -> {
                        val (a, b) = listOf(contact, touch).map { crossing(it, mark.near, mark.face.surface, tolerance) ?: refuse() }
                        val (foot, top) = Vertex(contact.point(a)) to Vertex(touch.point(b))
                        Triple(a, b, Stop(mark, foot, top, top, ending(surface, mark.face.surface, foot, top, tolerance) ?: refuse()))
                    }
                }
            }
            val (low, high) = stops
            val onWall = Edge(contact, low.first, high.first, low.third.foot, high.third.foot)
            val between = Edge(touch, low.second, high.second, low.third.touch, high.third.touch)
            return Stretch(low.third, high.third, Laid(surface, spine), Along(onWall, true), Along(between, true), null)
        }

        private fun resting(from: Mark, to: Mark, floor: Curve, middle: Vec3): Stretch {
            val (onWall, onFloor) = ordinary.contactOn(sides.outer) to ordinary.contactOn(sides.between)
            val (low, high) = listOf(from, to).map { mark ->
                when (mark) {
                    is Cut -> stop(mark)
                    is Open -> {
                        val at = { curve: Curve, near: Vertex ->
                            Vertex(curve.point(crossing(curve, curve.parameter(near.position), mark.face.surface, tolerance) ?: refuse()))
                        }
                        val (foot, top) = at(onWall, mark.rim.vertex) to at(onFloor, mark.rim.vertex)
                        val across = ending(ordinary.surface, mark.face.surface, foot, top, tolerance) ?: refuse()
                        // Where the rounds touch at the very end, nothing of the step's face lies between them there.
                        val rest = at(floor, mark.root.vertex).takeIf { it.position.distanceTo(top.position) > tolerance.linear } ?: top
                        Stop(mark, foot, top, rest, across)
                    }
                }
            }
            val contact = piece(onWall, low.foot, high.foot, middle)
            val top = piece(onFloor, low.touch, high.touch, middle)
            return Stretch(low, high, Laid(ordinary.surface, ordinary.path), contact, top, piece(floor, low.rest, high.rest, middle))
        }
    }
}

/** [curve], which closes on itself, as one edge from its place nearest [like]'s start; null where it does not close. */
internal fun closedLike(curve: Curve, like: Edge): Edge? {
    val period = curve.period ?: return null
    val start = curve.parameter(like.startVertex.position)
    val vertex = Vertex(curve.point(start))
    return Edge(curve, start, start + period, vertex, vertex)
}

/** [curve] from [low] to [high] by way of its point nearest [through], as an edge, with whether it runs that way. */
private fun piece(curve: Curve, low: Vertex, high: Vertex, through: Vec3): ChangingStep.Along {
    val (a, b) = curve.parameter(low.position) to curve.parameter(high.position)
    val period = curve.period
        ?: return if (a <
            b
        ) {
            ChangingStep.Along(Edge(curve, a, b, low, high), true)
        } else {
            ChangingStep.Along(Edge(curve, b, a, high, low), false)
        }
    val (middle, end) = wrapped(curve.parameter(through), a, period) to wrapped(b, a, period)
    return if (middle < end) {
        ChangingStep.Along(Edge(curve, a, end, low, high), true)
    } else {
        ChangingStep.Along(Edge(curve, b, wrapped(a, b, period), high, low), false)
    }
}

/** [curve] the shorter way from [from] to [to], as an edge, with whether it runs that way. */
internal fun shortWay(curve: Curve, from: Vertex, to: Vertex): ChangingStep.Along {
    val (a, b) = curve.parameter(from.position) to curve.parameter(to.position)
    val period = curve.period
        ?: return if (a <
            b
        ) {
            ChangingStep.Along(Edge(curve, a, b, from, to), true)
        } else {
            ChangingStep.Along(Edge(curve, b, a, to, from), false)
        }
    val ahead = wrapped(b - a, 0.0, period)
    return if (ahead <= period / 2) {
        ChangingStep.Along(Edge(curve, a, a + ahead, from, to), true)
    } else {
        ChangingStep.Along(Edge(curve, b, b + period - ahead, to, from), false)
    }
}

/** Where a round's [surface] ends on [other], from [from] to [to], both on both; null where they meet along no curve there. */
internal fun ending(surface: Surface, other: Surface, from: Vertex, to: Vertex, tolerance: Tolerance): ChangingStep.Along? {
    val plane = other as? Plane
    if (surface is Pipe && plane != null) return PipeEnd(surface, plane, tolerance).between(from, to)
    val (a, b) = from.position to to.position
    val low = Vec3(minOf(a.x, b.x), minOf(a.y, b.y), minOf(a.z, b.z))
    val high = Vec3(maxOf(a.x, b.x), maxOf(a.y, b.y), maxOf(a.z, b.z))
    val curves = (
        intersect(
            surface,
            other,
            tolerance,
            Aabb(low, high).grown(a.distanceTo(b)),
        ) as? SurfaceIntersection.Curves
        )?.curves
    val off = { curve: Curve -> listOf(a, b).maxOf { curve.point(curve.parameter(it)).distanceTo(it) } }
    return curves.orEmpty().minByOrNull(off)?.let { shortWay(it, from, to) }
}

/**
 * Where [pipe] ends on [plane]: looked at from where its spine comes through the plane, the point of the pipe out each
 * way in the plane, with the curve's direction there, square to the pipe's normal and the plane's; fitted. A pipe
 * along a fitted spine is too intricate to search for all it shares with a plane.
 */
private class PipeEnd(private val pipe: Pipe, private val plane: Plane, private val tolerance: Tolerance) {
    private var lost = false

    private fun centre(of: Vec3): Vec3 = pipe.spine.point(pipe.spine.parameter(of))

    /** The pipe's point out from [through] along [ray], and how it moves as the ray turns towards [turning]. */
    private fun at(through: Vec3, ray: Vec3, turning: Vec3): Pair<Vec3, Vec3> {
        val out = newton(
            pipe.radius,
            { t -> (through + ray * t).let { it.distanceTo(centre(it)) } - pipe.radius },
            { t -> (through + ray * t).let { (it - centre(it)).normalized() } dot ray },
            tolerance,
        )
        val point = through + ray * (out ?: pipe.radius)
        val along = ((point - centre(point)) cross plane.normal(plane.parameters(point))).normalized()
        val rate = along dot turning
        if (out == null || abs(rate) <= tolerance.angular) lost = true
        return point to along * (point.distanceTo(through) / (if (rate == 0.0) 1.0 else rate))
    }

    /** The end from [from] to [to], both on the pipe and the plane; null where it is not found all the way. */
    fun between(from: Vertex, to: Vertex): ChangingStep.Along? {
        val spine = pipe.spine
        val through = crossing(spine, spine.parameter(from.position), plane, tolerance)?.let(spine::point) ?: return null
        val (a, b) = (from.position - through) to (to.position - through)
        val x = a.normalized()
        val y = (b - x * (b dot x)).normalized()
        val state = { angle: Double -> at(through, x * cos(angle) + y * sin(angle), y * cos(angle) - x * sin(angle)) }
        val end = atan2(b dot y, b dot x)
        val curve = hermiteThrough({ state(it).first }, { state(it).second }, 0.0, end, tolerance.linear)
        return if (lost) null else ChangingStep.Along(Edge(curve, 0.0, end, from, to), true)
    }
}

/** The arc of [radius] about [centre] from [from] to [to], the shorter way. */
internal fun arc(centre: Vec3, from: Vertex, to: Vertex, radius: Double): Edge {
    val x = (from.position - centre).normalized()
    val reach = to.position - centre
    val y = (reach - x * (reach dot x)).normalized()
    return Edge(Circle(Frame(centre, x, y), radius), 0.0, atan2(reach dot y, reach dot x), from, to)
}
