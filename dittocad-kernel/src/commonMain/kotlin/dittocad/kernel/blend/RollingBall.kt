package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meet
import dittocad.kernel.geometry.PAST_BORDER
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * A fillet along an edge between any two faces: a ball of the radius rolled between them. Its centre runs where the
 * faces' offsets by the radius meet, on the branch beside the edge, and it touches each face at the centre's nearest
 * point. A centre path that is a line or a circle sweeps a cylinder or a torus, which keep volumes exact; any other path
 * sweeps a pipe round it. Along a closed edge the blend is a band; along an open one its ends are its corners' work.
 */
internal class RollingBall(
    val edge: Edge,
    uses: List<Pair<Face, Coedge>>,
    section: Section,
    private val name: String,
    private val tolerance: Tolerance,
) {
    val first: Face = uses.single { it.second.forward }.first
    val second: Face = uses.single { !it.second.forward }.first

    /** The ball's radius. */
    val size: Double = (section as? Section.Round)?.radius ?: fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "chamfers on curved edges other than square rims are not built yet: their contacts are offset curves on each face",
        listOf(edge.midpoint),
        listOf(first.name, second.name),
    )
    private val middle = edge.curve.point((edge.start + edge.end) / 2)
    private val travel = edge.curve.derivative((edge.start + edge.end) / 2).normalized()
    private val intoFirst = first.normalAt(middle) cross travel
    private val intoSecond = (travel cross second.normalAt(middle)).also { into ->
        if ((intoFirst + into).length <= tolerance.angular) {
            fail(
                FailureKind.INVALID_INPUT,
                "${first.name} and ${second.name} run on smoothly into each other at this edge: no ball rolls between them",
                listOf(middle),
                listOf(first.name, second.name),
            )
        }
    }

    val convex: Boolean = (intoFirst dot second.normalAt(middle)) < 0.0

    private fun offsetOf(face: Face): Surface = face.surface.offset(size * (if (convex) -1.0 else 1.0) * (if (face.forward) 1.0 else -1.0))

    private val firstOffset = offsetOf(first)
    private val secondOffset = offsetOf(second)

    /**
     * The ball's centre beside the edge's middle: first as the faces' tangent planes there place it, then carried by
     * Newton's steps onto both faces' offsets, across the edge. Where the faces meet at a shallow angle the planes place
     * it poorly: a hole that only just breaks through a face, its wall 25° off it, has its 0.4 mm ball touch both over a
     * millimetre from the lip. Where the steps do not settle, the planes' place stands.
     */
    val nearCentre: Vec3 = run {
        val bisector = (intoFirst + intoSecond).normalized()
        val half = (intoFirst dot bisector).coerceIn(-1.0, 1.0)
        settled(middle + bisector * (size / sqrt(maxOf(1.0 - half * half, Double.MIN_VALUE))))
    }

    /** [start] carried onto both offsets, each step the least move that meets both as their tangent planes have it. */
    private fun settled(start: Vec3): Vec3 = generateSequence(start, ::stepped).take(SETTLING_STEPS).firstOrNull(::onBoth) ?: start

    private fun onBoth(at: Vec3): Boolean = listOf(firstOffset, secondOffset).all {
        abs(it.signedDistance(at)) <= tolerance.linear * SETTLED
    }

    /** One Newton's step from [at] towards both offsets: the step α a + β b with a·step and b·step closing each gap; null where none. */
    private fun stepped(at: Vec3): Vec3? {
        val (gapFirst, gapSecond) = firstOffset.signedDistance(at) to secondOffset.signedDistance(at)
        val a = firstOffset.normal(firstOffset.parameters(at))
        val b = secondOffset.normal(secondOffset.parameters(at))
        val across = a dot b
        val det = 1.0 - across * across
        val alpha = (-gapFirst + across * gapSecond) / det
        val beta = (-gapSecond + across * gapFirst) / det
        return (at + a * alpha + b * beta).takeIf { det > tolerance.angular * tolerance.angular && it.isFinite }
    }

    /** The ends of the edge where its two faces touch, running on into each other: the fillet narrows to nothing there. */
    val vanishing: Set<Vertex> = listOf(edge.startVertex, edge.endVertex).filterTo(HashSet()) { end ->
        !edge.isClosed && touchingAt(first, second, end.position, size, tolerance)
    }

    /**
     * How far the contacts may end from each [vanishing] end: the faces touch there only as closely as their surfaces
     * were fitted, so the ball's feet from its centre at the end miss the vertex by as much as their normals part, times
     * the radius, and by as far as the file left the vertex off either face.
     */
    val vanishingGaps: Map<Vertex, Double> = vanishing.associateWith { end ->
        val at = end.position
        size * (first.normalAt(at) - second.normalAt(at)).length + abs(first.surface.signedDistance(at)) +
            abs(second.surface.signedDistance(at))
    }

    /**
     * Where the centre path ends at a [vanishing] end: the ball touches both faces at the vertex itself, its centre the
     * radius in from it along their shared normal. The offsets touch there rather than cross.
     */
    private val tangentEnds: List<Vec3> = vanishing.map { end ->
        end.position + first.normalAt(end.position) * (if (convex) -size else size)
    }

    /** The ball's centre path: the branch of the offsets' meeting nearest the edge, ending where the fillet narrows to nothing. */
    val path: Curve = run {
        val reach = size * REGION_IN_RADII
        val region = Aabb(edge.bounds.min, edge.bounds.max).including(nearCentre).grown(reach)
        // An edge run on past where a file drew a face, as one a round was taken off along, has its ball's path out there
        // too: it is followed as far past the border as the edge's ends lie and the ball reaches beyond them. Its centre
        // beside the edge may lie further out than a search of the region seeds, and the branch is then followed from it,
        // settled on both offsets.
        val out = listOf(edge.startVertex.position, edge.endVertex.position).maxOf {
            maxOf(first.surface.beyond(it), second.surface.beyond(it))
        }
        val past = if (out > 0.0) out + size else 0.0
        val meeting =
            intersect(Meet(firstOffset, secondOffset, tolerance, region, null, ends = tangentEnds, followedPast = past), null) { true }
        val searched = (meeting as? SurfaceIntersection.Curves)?.curves.orEmpty().filter { !edge.isClosed || it.period != null }
            .filter { it.point(it.parameter(nearCentre)).distanceTo(nearCentre) <= size }
        val unsearched = maxOf(firstOffset.beyond(nearCentre), secondOffset.beyond(nearCentre)) > region.size.length * PAST_BORDER
        searched.minByOrNull { it.point(it.parameter(nearCentre)).distanceTo(nearCentre) }?.let(::betweenEnds)
            ?: nearCentre.takeIf { unsearched && onBoth(it) }?.let { branchNear(firstOffset, secondOffset, it, region, tangentEnds, past) }
            ?: fail(
                FailureKind.INVALID_INPUT,
                "the fillet's ball does not fit between ${first.name} and ${second.name} all along the edge",
                listOf(edge.midpoint),
                listOf(first.name, second.name),
                remedy = "use a smaller radius",
            )
    }

    /** Where the ball touches [face]: the centre path moved back onto it ([footOf]). */
    private fun contact(face: Face): Curve = footOf(path, face.surface, tolerance)

    val firstContact: Curve = contact(first)
    val secondContact: Curve = contact(second)

    /** The contact curve on [face], one of the blend's two. */
    fun contactOn(face: Face): Curve = if (face === first) firstContact else secondContact

    private fun nearMiddle(curve: Curve): Vec3 = curve.point(curve.parameter(middle))

    /** The ball's surface: a cylinder about a straight path, a torus about a circular one, a pipe otherwise, seamed away from the blend. */
    val surface: Surface = when (val centre = path) {
        is Line -> Cylinder(Frame.fromZ(centre.origin, centre.direction, nearCentre - middle), size)
        is Circle -> {
            val probe = Torus(centre.frame, centre.radius, size)
            probe.copy(seam = seamFor(probe.parameters(nearMiddle(firstContact)).y, probe.parameters(nearMiddle(secondContact)).y))
        }
        else -> {
            val probe = Pipe(centre, size, first.surface, -PI)
            probe.copy(seam = seamFor(probe.parameters(nearMiddle(firstContact)).y, probe.parameters(nearMiddle(secondContact)).y))
        }
    }

    /** Whether the blend face's outward normal is its surface's natural one: away from a convex fillet's centre path. */
    val surfaceForward: Boolean get() = convex

    /** A seam half a turn from the middle of the blend's angular span, so the face never crosses it. */
    private fun seamFor(from: Double, to: Double): Double = from + wrapped(to - from, -PI, TWO_PI) / 2 - PI

    /**
     * No edge of the two faces but its neighbours at its corners may reach into the ball's tube where the ball rolls, or
     * the ball would roll into it. The tube's surface goes on round the whole of its centre's path; only where the ball
     * rolls along the edge counts: an edge further round it, as on the far side of a rounded corner or lying on the tube
     * where another fillet's contact runs on the same circle, is no matter. Nor are the edges [ended] on the ball's own
     * contact, where it rolls on across them onto the next face, nor those [smooth] between one of its faces and one that
     * face runs on into smoothly, which it rolls on across the same way. At an end [handed] on to another blend the ball goes no
     * further than the edge does: the other blend's has it from there.
     */
    fun requireRoom(
        ended: Set<Edge> = emptySet(),
        handed: Set<Vertex> = emptySet(),
        endsAt: Map<Vertex, Vec3> = emptyMap(),
        smooth: (Edge) -> Boolean = { false },
    ) {
        val ends = setOf(edge.startVertex, edge.endVertex)
        val crowding = (first.edges + second.edges).filter {
            it !== edge && it !in ended && it.startVertex !in ends && it.endVertex !in ends && !smooth(it)
        }.filter { other ->
            curveSurfaceContact(other.curve, other.start, other.end, surface, tolerance).let { contact ->
                if (contact.liesOnSurface) {
                    liesWhereRolled(other, handed, endsAt)
                } else {
                    contact.parameters.any {
                        rolledOver(other.curve.point(it), handed, endsAt)
                    }
                }
            }
        }
        if (crowding.isNotEmpty()) {
            fail(
                FailureKind.INVALID_INPUT,
                "the fillet is too large for this edge: its ball reaches ${crowding.size} edge(s) beside it",
                crowding.map { it.midpoint },
                listOf(first.name, second.name),
                remedy = "use a smaller radius",
            )
        }
    }

    /**
     * Whether [other], an edge lying on the ball's tube, as another fillet's contact on the circle this one's contact
     * runs along, lies anywhere the ball rolls: one of its ends does, or the edge passes the ball at the blended edge's
     * middle.
     */
    private fun liesWhereRolled(other: Edge, handed: Set<Vertex>, endsAt: Map<Vertex, Vec3>): Boolean {
        if (listOf(other.startVertex, other.endVertex).any { rolledOver(it.position, handed, endsAt) }) return true
        val passing = other.parameterOf(middle)
        return passing > other.start && passing < other.end && rolledOver(other.curve.point(passing), handed, endsAt)
    }

    /**
     * The stretch of [branch] the ball rolls along: from the [tangentEnds] it passes nearest before the edge's middle to
     * the nearest after. Two offsets touching at a vanishing end meet there in a node, where a branch may run on past it,
     * or loop back to it; the ball's path ends at the node.
     */
    private fun betweenEnds(branch: Curve): Curve {
        if (branch !is IntersectionCurve || branch.period != null || tangentEnds.isEmpty()) return branch
        val knots = branch.trace.knots
        val at = branch.parameter(nearCentre)
        val nodes = branch.trace.points.indices.filter { index ->
            tangentEnds.any { it.distanceTo(branch.trace.points[index]) <= tolerance.linear }
        }.map { knots[it] }
        val from = nodes.filter { it < at }.maxOrNull() ?: knots.first()
        val to = nodes.filter { it > at }.minOrNull() ?: knots.last()
        // A branch that leaves the node and comes back to it, with one end of the edge vanishing: the ball runs from the
        // node the near way, and the far way only past the edge's other end as far as the ball reaches beyond it.
        val looped = from in nodes && to in nodes && vanishing.size == 1
        val (start, end) = if (looped) shortOfReturning(branch, at, from, to) else from to to
        return if (start <= knots.first() && end >= knots.last()) branch else branch.between(start, end)
    }

    /**
     * The stretch of [branch], a loop from a node at [from] back to it at [to], that the ball rolls along from the near
     * node past [at]: on the far way no further than the ball reaches past the edge's other end, nor past where the loop
     * turns back to the node.
     */
    private fun shortOfReturning(branch: IntersectionCurve, at: Double, from: Double, to: Double): Pair<Double, Double> {
        val knots = branch.trace.knots
        val other = listOf(edge.startVertex, edge.endVertex).single { it !in vanishing }
        val nearFrom = at - from <= to - at
        val (low, high) = if (nearFrom) at to to else from to at
        val far = knots.filter { it > low && it < high }.minByOrNull { branch.point(it).distanceTo(other.position) } ?: return from to to
        val node = branch.point(if (nearFrom) from else to)
        val beyond = knots.filter { if (nearFrom) it in far..to else it in from..far }
        val turn = beyond.maxByOrNull { branch.point(it).distanceTo(node) } ?: far
        return if (nearFrom) from to minOf(to, far + size, turn) else maxOf(from, far - size, turn) to to
    }

    /**
     * Whether [p], on the ball's tube, lies where the ball rolls: its centre's nearest point within the edge's stretch,
     * or within a radius past either end, where the ball at the corner still reaches, but for an end [handed] on or one
     * where the fillet narrows to nothing ([vanishing]). An end
     * handed on stops where the corner ends the ball, by where it touches the faces there ([endsAt]): a corner ball sets
     * it back from the corner, short of where the ball would reach an edge below the corner.
     */
    private fun rolledOver(p: Vec3, handed: Set<Vertex>, endsAt: Map<Vertex, Vec3>): Boolean {
        if (edge.isClosed) return true
        val at = { q: Vec3 -> path.parameter(q) }
        val endOf = { corner: Vertex -> at(endsAt[corner] ?: corner.position) }
        val (from, to, middle) = Triple(endOf(edge.startVertex), endOf(edge.endVertex), at(this.middle))
        val margin = size / maxOf(path.derivative(middle).length, tolerance.linear)
        val (atStart, atEnd) = listOf(edge.startVertex, edge.endVertex).map { if (it in handed || it in vanishing) 0.0 else margin }
        val period = path.period
            ?: return if (from <= to) at(p) in from - atStart..to + atEnd else at(p) in to - atEnd..from + atStart
        // Round a closed path the stretch is the way from one end to the other that the edge runs, from its start past its
        // middle: where the corners end the ball short of the edge's own ends, as on an edge shorter than their set-backs,
        // the ends so given may both lie before its middle.
        val (start, end) = at(edge.startVertex.position) to at(edge.endVertex.position)
        val forward = wrapped(middle - start, 0.0, period) <= wrapped(end - start, 0.0, period)
        val (low, high) = if (forward) from to to else to to from
        val (before, after) = if (forward) atStart to atEnd else atEnd to atStart
        return wrapped(at(p) - low, -before, period) <= wrapped(high - low, 0.0, period) + after
    }

    private fun closedEdge(curve: Curve): Edge {
        val vertex = Vertex(curve.point(0.0))
        return Edge(curve, 0.0, checkNotNull(curve.period), vertex, vertex)
    }

    private val onFirst: Edge by lazy { closedEdge(firstContact) }
    private val onSecond: Edge by lazy { closedEdge(secondContact) }

    /** Whether a closed edge runs the way the blended edge does, judged where it passes the edge's middle. */
    private fun runsAlong(contact: Edge): Boolean = contact.curve.derivative(contact.parameterOf(middle)) dot travel > 0.0

    /** On a closed edge, the contact edge that replaces it on [face], used as the face used the edge. */
    fun closedContactUse(face: Face): Coedge? = when {
        face === first -> Coedge(onFirst, runsAlong(onFirst))
        face === second -> Coedge(onSecond, !runsAlong(onSecond))
        else -> null
    }

    /** On a closed edge, the blend's face: a band between its two contact edges. */
    val band: Face by lazy {
        Face(
            surface,
            convex,
            listOf(Loop(listOf(Coedge(onFirst, !runsAlong(onFirst)))), Loop(listOf(Coedge(onSecond, runsAlong(onSecond))))),
            FaceName(listOf(first.name.value, second.name.value).sorted().joinToString("|", "$name[", "]")),
        )
    }

    private companion object {
        const val REGION_IN_RADII = 3.0

        /** The most Newton's steps the ball's centre is carried onto the offsets in, and how near it then lies, in resolutions. */
        const val SETTLING_STEPS = 50
        const val SETTLED = 1e-3
    }
}

/**
 * Where balls centred along [path] touch [surface]: the path moved back onto it, in closed form where the path is a conic
 * on a plane, a circle square to a cylinder's axis or a line along one, and else each centre's nearest point.
 */
internal fun footOf(path: Curve, surface: Surface, tolerance: Tolerance): Curve {
    val shift = { at: Vec3 -> surface.point(surface.parameters(at)) - at }
    return when {
        surface is Plane && path is Circle -> path.copy(frame = path.frame.copy(origin = path.frame.origin + shift(path.frame.origin)))
        surface is Plane && path is Ellipse -> path.copy(frame = path.frame.copy(origin = path.frame.origin + shift(path.frame.origin)))
        surface is Cylinder && path is Circle && (surface.frame.z cross path.frame.z).length <= tolerance.angular ->
            path.copy(radius = surface.radius)
        surface is Cylinder && path is Ellipse -> aboutAxis(path, surface, tolerance) ?: ContactCurve(path, surface)
        path is Line &&
            (surface is Plane || (surface is Cylinder && (surface.frame.z cross path.direction).length <= tolerance.angular)) ->
            Line(path.origin + shift(path.origin), path.direction)
        else -> ContactCurve(path, surface)
    }
}

/**
 * [path], an ellipse on a cylinder about [cylinder]'s axis, as a slanted plane cuts one, moved out or in to [cylinder]
 * square to the axis: every point keeps its height along the axis and its turn about it, so the ellipse stays one, its
 * parts across the axis stretched or shrunk alike. Null where [path] does not lie on such a cylinder, or one of its axes
 * does not lie square to the cylinder's, which keeps the two square once stretched.
 */
private fun aboutAxis(path: Ellipse, cylinder: Cylinder, tolerance: Tolerance): Ellipse? {
    val axis = cylinder.frame.z
    val across = { v: Vec3 -> v - axis * (v dot axis) }
    val (major, minor) = path.frame.x * path.major to path.frame.y * path.minor
    val (wide, narrow) = across(major) to across(minor)
    val size = path.major + path.minor
    val onIt = across(path.frame.origin - cylinder.frame.origin).length <= tolerance.linear &&
        abs(wide dot narrow) <= tolerance.linear * size && abs(wide.length - narrow.length) <= tolerance.linear &&
        minOf(abs(major dot axis), abs(minor dot axis)) <= tolerance.linear
    if (!onIt) return null
    val scale = cylinder.radius / wide.length
    val (x, y) = (wide * scale + axis * (major dot axis)) to (narrow * scale + axis * (minor dot axis))
    return Ellipse(Frame(path.frame.origin, x.normalized(), y.normalized()), x.length, y.length)
}
