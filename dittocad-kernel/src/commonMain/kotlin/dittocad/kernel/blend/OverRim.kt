package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * A concave fillet's ball where it rolls on [floor] and over [rim], the convex edge where [wall] turns out round the body
 * onto the face beyond, as a wall lower than the fillet's contact on it would have (report 162): the ball touches the
 * floor and passes through the rim, its centre its radius from each, and the wall under it is gone. Its contact on the
 * wall's side is the rim itself; its surface runs from its contact on the floor to the rim, where it meets the face beyond at an angle.
 */
internal class OverRoll(val edge: Edge, uses: List<Pair<Face, Coedge>>, over: Over, val size: Double, tolerance: Tolerance) {
    val floor: Face = over.floor
    val wall: Face = over.wall
    val rim: Edge = over.rim
    val first: Face = uses.single { it.second.forward }.first
    val second: Face = uses.single { !it.second.forward }.first

    private val middle = edge.curve.point((edge.start + edge.end) / 2)

    /**
     * The centre of the ball through the rim's middle that touches the floor, on the side of the floor's tangent plane
     * the body is not, the farther of the two from the blended edge: the nearer one's ball would cut into the wall.
     */
    val nearCentre: Vec3 = centreThrough(rim.midpoint, rim.curve.derivative((rim.start + rim.end) / 2))

    private fun centreThrough(q: Vec3, along: Vec3): Vec3 {
        val d = along.normalized()
        val foot = floor.surface.point(floor.surface.parameters(q))
        val n = floor.normalAt(foot)
        val u = (n - d * (n dot d)).normalized()
        val w = d cross u
        // Centres q + r(cos θ u + sin θ w) a radius off the floor's tangent plane: n·u cos θ + n·w sin θ = 1 - n·(q - foot) / r.
        val (a, b) = (n dot u) to (n dot w)
        val c = 1.0 - (n dot (q - foot)) / size
        val reach = sqrt(a * a + b * b)
        if (abs(c) > reach) noRoll("its ball cannot touch the floor and pass through the rim", q)
        val (base, spread) = atan2(b, a) to kotlin.math.acos(c / reach)
        return listOf(base + spread, base - spread).map { q + (u * kotlin.math.cos(it) + w * kotlin.math.sin(it)) * size }
            .maxBy { edge.distanceTo(it) }
    }

    private fun noRoll(why: String, at: Vec3): Nothing = fail(
        FailureKind.INVALID_INPUT,
        "the fillet's ball does not roll over the top of ${wall.name}: $why",
        listOf(at),
        listOf(floor.name, wall.name),
        remedy = "use a smaller radius",
    )

    /** The ball's centre path: as far as its radius from the floor and from the rim, the branch through [nearCentre]. */
    val path: Curve = run {
        val offset = floor.surface.offset(size * (if (floor.forward) 1.0 else -1.0))
        val straight = (rim.curve as? Line)?.takeIf { edge.curve is Line && floor.surface is Plane }
        if (straight != null && abs(floor.normalAt(middle) dot straight.direction) <= tolerance.angular) {
            Line(nearCentre, straight.direction)
        } else {
            // Every centre lies a radius from a point of the rim.
            val region = Aabb(rim.bounds.min, rim.bounds.max).grown(size)
            // The rim lies on the wall, whose normal is square to it all along, as a pipe's reference must be.
            val meeting = intersect(offset, Pipe(rim.curve, size, wall.surface, -PI), tolerance, region)
            (meeting as? SurfaceIntersection.Curves)?.curves.orEmpty()
                .minByOrNull { it.point(it.parameter(nearCentre)).distanceTo(nearCentre) }
                ?.takeIf { it.point(it.parameter(nearCentre)).distanceTo(nearCentre) <= size }
                ?: noRoll("no path holds its centre a radius from both", middle)
        }
    }

    val floorContact: Curve = footOf(path, floor.surface, tolerance)

    /** Where the ball touches [face], one of the blend's two: the floor along its contact, the wall's side along the rim. */
    fun contactOn(face: Face): Curve = if (face === floor) floorContact else rim.curve

    /** The ball's surface: a cylinder about a straight path, a pipe otherwise, seamed away from the blend. */
    val surface: Surface = when (val centre = path) {
        is Line -> Cylinder(Frame.fromZ(centre.origin, centre.direction, nearCentre - middle), size)
        else -> {
            val probe = Pipe(centre, size, floor.surface, -PI)
            val onFloor = floorContact.point(floorContact.parameter(nearCentre))
            probe.copy(seam = seamBetween(probe.parameters(onFloor).y, probe.parameters(rim.midpoint).y))
        }
    }

    val ending: Ending get() = Ending(edge, first, second, ::contactOn, surface, size, centre = nearCentre)

    /** The ball's centre where it passes through [p], a point of the rim. */
    fun centreAt(p: Vec3): Vec3 = path.point(path.parameter(p))
}

/** A seam half a turn from the middle of the angular span [from] to [to], so a face between them never crosses it. */
internal fun seamBetween(from: Double, to: Double): Double = from + wrapped(to - from, -PI, TWO_PI) / 2 - PI

/**
 * A concave fillet of [radius] on [chosen] edges of [body] whose ball, rolled between an edge's two faces, would touch one
 * of them past its rim, the convex edge where it turns out round the body, as a pocket's wall lower than the fillet's
 * contact on it ([OverRoll]). Each such edge is split where its contact reaches the rim, and so is the rim there; past
 * that the ball rolls over the rim. [body] is the body with those splits, [edges] the chosen edges in it.
 */
internal class OverRims private constructor(
    val body: Body,
    val edges: List<Edge>,
    /** The stretches whose ball rolls over a rim, each with its floor, wall and the piece of the rim it rolls on. */
    private val over: Map<Edge, Over>,
    /** Each split in a chosen edge where its ball comes to the rim, with the split it makes in the rim. */
    private val switches: Map<Vertex, Vertex>,
    private val radius: Double,
    private val tolerance: Tolerance,
) {
    val rolls: Map<Edge, OverRoll> =
        over.mapValues { (edge, roll) -> OverRoll(edge, checkNotNull(body.usesOf[edge]), roll, radius, tolerance) }

    /** The rims the balls roll over, and their neighbours where a ball comes to one: no edge for a ball to run into. */
    val rims: Set<Edge> = over.values.map { it.rim }.toSet() + switches.values.flatMap { body.edgesEnding(it) }

    /** Each wall's edges the balls take: the stretches rolled over it and the rims they roll on. */
    val taken: Map<Face, Set<Edge>> = over.entries.groupBy({ it.value.wall }, { setOf(it.key, it.value.rim) })
        .mapValues { (_, sets) -> sets.flatten().toSet() }

    private val joints = HashMap<Vertex, Joint?>()

    /** The joint at [vertex] where a stretch rolled over a rim ends; null where none does. */
    fun jointAt(vertex: Vertex): Joint? = joints.getOrPut(vertex) {
        val here = body.edgesEnding(vertex).filter { it in rolls }
        when {
            here.isEmpty() -> null
            vertex in switches -> switched(vertex, here.single())
            here.size == 2 -> metOverRims(vertex, rolls.getValue(here[0]), rolls.getValue(here[1]))
            else -> fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a fillet rolling over the top of a wall ending at this corner is not built yet",
                listOf(vertex.position),
                rolls.getValue(here.first()).let { listOf(it.floor.name, it.wall.name) },
            )
        }
    }

    /** At a split where the ball comes to the rim: both stretches end on the ball's arc from the floor to the rim's split. */
    private fun switched(vertex: Vertex, rolled: Edge): Joint {
        val roll = rolls.getValue(rolled)
        val normal = body.edgesEnding(vertex).single { it !== rolled }
        val onRim = switches.getValue(vertex)
        val centre = roll.centreAt(onRim.position)
        val onFloor = Vertex(roll.floor.surface.point(roll.floor.surface.parameters(centre)))
        val arc = arcThrough(centre, onFloor, onRim, vertex.position)
        return Joint(
            contacts = mapOf(
                (rolled to roll.floor) to onFloor,
                (rolled to roll.wall) to onRim,
                (normal to roll.floor) to onFloor,
                (normal to roll.wall) to onRim,
            ),
            blendEnds = mapOf(rolled to listOf(arc), normal to listOf(arc)),
        )
    }

    /**
     * Where two stretches rolled over rims meet at a corner of their floor and two walls, the rims meeting at the top of
     * the edge between the walls: one ball passes through that point, both end on its arc from the floor to it, and the
     * edge between the walls lies under the blend.
     */
    private fun metOverRims(vertex: Vertex, a: OverRoll, b: OverRoll): Joint {
        val top = listOf(a.rim.startVertex, a.rim.endVertex).singleOrNull { it === b.rim.startVertex || it === b.rim.endVertex }
        val between = body.edgesEnding(vertex).singleOrNull { it !== a.edge && it !== b.edge }
            ?.takeIf { it.startVertex === top || it.endVertex === top }
        if (a.floor !== b.floor || top == null || between == null) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "fillets rolling over the tops of two walls that do not meet at one corner are not built yet",
                listOf(vertex.position),
                listOf(a.floor.name, a.wall.name, b.wall.name),
            )
        }
        val centre = a.centreAt(top.position)
        val onFloor = Vertex(a.floor.surface.point(a.floor.surface.parameters(centre)))
        val arc = arcThrough(centre, onFloor, top, vertex.position)
        return Joint(
            contacts = mapOf(
                (a.edge to a.floor) to onFloor,
                (a.edge to a.wall) to top,
                (b.edge to b.floor) to onFloor,
                (b.edge to b.wall) to top,
            ),
            blendEnds = mapOf(a.edge to listOf(arc), b.edge to listOf(arc)),
            gone = setOf(between),
        )
    }

    private fun arcThrough(centre: Vec3, from: Vertex, to: Vertex, near: Vec3): Edge {
        val axis = (from.position - centre) cross (to.position - centre)
        return along(Circle(Frame.fromZ(centre, axis, from.position - centre), radius), from, to, near)
    }

    companion object {
        /** The rolls over rims of a [radius] fillet of [edges] of [body]; null where no ball reaches a rim. */
        fun of(body: Body, edges: List<Edge>, radius: Double, name: String, tolerance: Tolerance): OverRims? {
            val found = edges.distinct().flatMap { edge -> reaches(body, edge, radius, name, tolerance) }
            if (found.isEmpty()) return null
            return Splitting(body, found, tolerance).let { split ->
                OverRims(split.body, edges.flatMap(split::piecesOf), split.over, split.switches, radius, tolerance)
            }
        }

        /** Where [edge]'s ball, rolled between its faces, reaches past a rim of either. */
        private fun reaches(body: Body, edge: Edge, radius: Double, name: String, tolerance: Tolerance): List<Reach> {
            val uses = body.usesOf[edge].orEmpty()
            val (first, second) = concaveFaces(edge, uses) ?: return emptyList()
            val section = Section.Round(radius)
            val straight = edge.curve is Line && first.surface is Plane && second.surface is Plane
            val contactOn: (Face) -> Curve = if (straight) {
                Sweep(edge, first, second, section, tolerance)::contact
            } else {
                outcomeOf { RollingBall(edge, uses, section, name, tolerance) }.orNull()?.let { it::contactOn } ?: return emptyList()
            }
            return listOf(first to second, second to first).flatMap { (floor, wall) ->
                rimsOf(body, wall, edge, tolerance).mapNotNull { (rim, beyond) ->
                    reach(edge, Over(floor, wall, rim), beyond, contactOn(wall), tolerance)
                }
            }
        }

        /** The faces [edge] runs between, first the one it runs forward on, where it is open and concave; null otherwise. */
        private fun concaveFaces(edge: Edge, uses: List<Pair<Face, Coedge>>): Pair<Face, Face>? {
            if (uses.size != 2 || uses.count { it.second.forward } != 1 || edge.isClosed) return null
            val (first, second) = uses.single { it.second.forward }.first to uses.single { !it.second.forward }.first
            val at = edge.curve.point((edge.start + edge.end) / 2)
            val tangent = edge.curve.derivative((edge.start + edge.end) / 2)
            return (first to second).takeIf { ((first.normalAt(at) cross tangent) dot second.normalAt(at)) >= 0.0 }
        }

        /** The convex edges of [wall] apart from [edge] and those meeting it, each with the face beyond it. */
        private fun rimsOf(body: Body, wall: Face, edge: Edge, tolerance: Tolerance): List<Pair<Edge, Face>> {
            val ends = setOf(edge.startVertex, edge.endVertex)
            return wall.edges.filter { it !== edge && it.startVertex !in ends && it.endVertex !in ends }.mapNotNull { rim ->
                val uses = body.usesOf[rim].orEmpty()
                val beyond = uses.map { it.first }.singleOrNull { it !== wall } ?: return@mapNotNull null
                val (one, other) = uses.singleOrNull { it.second.forward }?.first to uses.singleOrNull { !it.second.forward }?.first
                if (one == null || other == null) return@mapNotNull null
                val t = (rim.start + rim.end) / 2
                val p = rim.curve.point(t)
                val convex = ((one.normalAt(p) cross rim.curve.derivative(t)) dot other.normalAt(p)) < -tolerance.angular
                (rim to beyond).takeIf { convex }
            }
        }

        /**
         * Where [contact], the ball's contact on [wall] along [edge], lies past [rim], beyond the face [beyond] there: the
         * stretch of the contact's parameter that does, which runs to one end of the edge, and where it reaches the rim.
         */
        private fun reach(edge: Edge, over: Over, beyond: Face, contact: Curve, tolerance: Tolerance): Reach? {
            val middle = contact.parameter(edge.curve.point((edge.start + edge.end) / 2))
            val near = { p: Vec3 ->
                contact.parameter(p).let { t -> contact.period?.let { middle + wrapped(t - middle, -it / 2, it) } ?: t }
            }
            val (from, to) = near(edge.startVertex.position) to near(edge.endVertex.position)
            val past = { t: Double ->
                val p = contact.point(t)
                beyond.surface.signedDistance(p) * (if (beyond.forward) 1.0 else -1.0) > tolerance.linear
            }
            val atRim = { t: Double -> over.rim.parameterOf(contact.point(t)).let { it > over.rim.start && it < over.rim.end } }
            val whole = Reach(edge, over, null).takeIf { past(middle) && atRim(middle) }
            val crossings = curveSurfaceContact(contact, minOf(from, to), maxOf(from, to), beyond.surface, tolerance).parameters
                .filter(atRim)
            if (crossings.size > 1) {
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "a fillet whose ball comes to the top of ${over.wall.name} more than once along its edge is not built yet",
                    crossings.map(contact::point),
                    listOf(over.floor.name, over.wall.name),
                )
            }
            val t = crossings.singleOrNull() ?: return whole
            val end = when {
                past((from + t) / 2) -> edge.startVertex
                past((t + to) / 2) -> edge.endVertex
                else -> return null
            }
            // Where the ball comes to the rim at the edge's end, it is past the rim all along, or nowhere.
            return splitAt(edge, contact.point(t), contact.derivative(t), tolerance)
                ?.let { split -> Reach(edge, over, contact.point(t), end, split) } ?: whole
        }

        /**
         * Where [edge] crosses the plane through [onRim] square to [along], the contact's way there: the edge's point under
         * the ball that comes to the rim, found by Newton's steps from the edge's point nearest it, taken while each comes
         * nearer the plane. Null where that lies at or past an end of the edge, more than the resolution off its own ends.
         */
        private fun splitAt(edge: Edge, onRim: Vec3, along: Vec3, tolerance: Tolerance): Double? {
            val d = along.normalized()
            val off = { t: Double -> abs((edge.curve.point(t) - onRim) dot d) }
            val steps = generateSequence(edge.parameterOf(onRim)) { t ->
                val slope = edge.curve.derivative(t) dot d
                (t - ((edge.curve.point(t) - onRim) dot d) / slope).takeIf { slope != 0.0 && it.isFinite() }
            }
            val found = steps.zipWithNext().takeWhile { (was, next) -> off(next) < off(was) }.lastOrNull()?.second
                ?: edge.parameterOf(onRim)
            val clear = listOf(edge.start, edge.end).all { edge.curve.point(it).distanceTo(edge.curve.point(found)) > tolerance.linear }
            return found.takeIf { it > edge.start && it < edge.end && clear && off(it) <= tolerance.linear }
        }
    }
}

/** A ball's [floor], the [wall] it rolls over and the [rim] of the wall it rolls on. */
internal data class Over(val floor: Face, val wall: Face, val rim: Edge)

/**
 * Where a ball rolled along [edge] lies [over] its rim: from [onRim], where its contact reaches the
 * rim, to the edge's end [overEnd]; the whole edge where [onRim] is null.
 */
internal class Reach(
    val edge: Edge,
    val over: Over,
    val onRim: Vec3?,
    val overEnd: Vertex? = null,
    /** The parameter of [edge] it is split at, under the ball that comes to the rim. */
    val split: Double = 0.0,
)

/** [body] with each edge [reaches] splits split there, and each rim where its ball reaches it. */
private class Splitting(source: Body, reaches: List<Reach>, tolerance: Tolerance) {
    private val pieces = HashMap<Edge, List<Edge>>()
    val switches = HashMap<Vertex, Vertex>()
    val over = HashMap<Edge, Over>()

    private fun split(edge: Edge, at: Double): Pair<Edge, Edge> {
        val vertex = Vertex(edge.curve.point(at))
        return Edge(edge.curve, edge.start, at, edge.startVertex, vertex) to Edge(edge.curve, at, edge.end, vertex, edge.endVertex)
    }

    val body: Body = run {
        val rimCuts = HashMap<Edge, Pair<Edge, Edge>>()
        val edgeCuts = HashMap<Edge, Pair<Edge, Edge>>()
        reaches.filter { it.onRim != null }.forEach { reach ->
            val onRim = checkNotNull(reach.onRim)
            val (low, high) = split(reach.over.rim, reach.over.rim.parameterOf(onRim)).also { rimCuts[reach.over.rim] = it }
            val rimSplit = low.endVertex
            val (before, after) = split(reach.edge, reach.split).also { edgeCuts[reach.edge] = it }
            switches[before.endVertex] = rimSplit
            val rolled = if (reach.overEnd === reach.edge.startVertex) before else after
            val farEnd = { piece: Edge -> if (piece.startVertex === rimSplit) piece.endVertex else piece.startVertex }
            val rimPiece = listOf(low, high).minBy { farEnd(it).position.distanceTo(checkNotNull(reach.overEnd).position) }
            over[rolled] = reach.over.copy(rim = rimPiece)
        }
        reaches.filter { it.onRim == null }.forEach { over[it.edge] = it.over }
        if (rimCuts.keys.any { it in edgeCuts } || reaches.groupBy { it.edge }.any { it.value.size > 1 }) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a fillet whose ball rolls over more than one rim along an edge is not built yet",
                reaches.map { it.edge.midpoint },
            )
        }
        (rimCuts + edgeCuts).forEach { (edge, two) -> pieces[edge] = two.toList() }
        val made = source.faces.associateWith { face ->
            if (face.edges.none { it in pieces }) {
                face
            } else {
                face.withLoops(
                    face.loops.map { loop ->
                        Loop(
                            loop.coedges.flatMap { use ->
                                pieces[use.edge]?.let { two -> (if (use.forward) two else two.reversed()).map { Coedge(it, use.forward) } }
                                    ?: listOf(use)
                            },
                        )
                    },
                )
            }
        }
        over.entries.forEach { it.setValue(Over(made.getValue(it.value.floor), made.getValue(it.value.wall), it.value.rim)) }
        Body(source.faces.map(made::getValue))
    }

    fun piecesOf(edge: Edge): List<Edge> = pieces[edge] ?: listOf(edge)
}
