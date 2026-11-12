package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * How each face of a body takes a new surface: offset along its normal, or tilted to a draft. [distanceOf] is how far it
 * moves along its outward normal to first order, which starts the search for where corners now lie; [smooth] is a
 * smooth edge's curve moved with its two faces.
 */
internal interface SurfaceMove {
    fun surfaceOf(face: Face): Surface

    fun distanceOf(face: Face): Double

    /** Whether the move closes [face] up: takes a curved face's radius to nothing or past it. */
    fun closesUp(face: Face): Boolean = false

    /** Whether faces the move closes up are taken out and the faces round them brought together, flat ones too. */
    val closing: Boolean get() = false

    /** [edge]'s curve where its faces [a] and [b] meet smoothly, moved with them to run [start] to [end]. */
    fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve
}

/**
 * [whole] with each face on the surface [move] gives it, its topology kept but for the faces the move closes up, which
 * are taken out first: each vertex where its faces' new surfaces
 * meet, each edge where its two faces meet at an angle on where their new surfaces meet near it, and each edge where they
 * meet smoothly as [move] carries it, each spanned between its moved corners and running the way it ran. The faces are
 * named by [rename]. A move that would close a flat face up or turn a face inside out is not built yet.
 */
internal class Resurfacing(
    whole: Body,
    private val move: SurfaceMove,
    private val tolerance: Tolerance,
    private val rename: (FaceName) -> FaceName = { it },
    private val depth: Int = 0,
) {
    /** The body without the faces the move closes up, the faces round each brought together ([Collapse]). */
    private val body: Body = Collapse(whole, closing(whole)).result()

    /**
     * The curved faces of [whole] the move closes up: those whose radius it takes to nothing, and with each a cone
     * that ends on it at its own widest, as a chamfer's turn round a rounded upright does: once the upright's fillet has
     * closed, nothing is left of the turn for the chamfer to go round.
     */
    private fun closing(whole: Body): Set<Face> {
        val shut = whole.faces.filter(move::closesUp).toSet()
        if (shut.isEmpty()) return shut
        val users = whole.faces.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
        val cones = whole.faces.filter { face ->
            val cone = face.surface as? Cone
            cone != null && face !in shut && run {
                val out = { p: Vec3 -> (p - cone.frame.origin).let { (it - cone.frame.z * (it dot cone.frame.z)).length } }
                val widest = face.edges.flatMap { listOf(it.startVertex, it.endVertex) }.maxOf { out(it.position) }
                face.edges.any { edge ->
                    val atWidest = listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position)
                        .all { abs(out(it) - widest) <= tolerance.linear }
                    atWidest && users.getValue(edge).any { it in shut }
                }
            }
        }
        return shut + cones
    }

    private val facesOf: Map<Edge, List<Face>> = facesOfEdges(body)

    private val facesAt: Map<Vertex, List<Face>> = facesAtVertices(body)

    private val surfaces: Map<Face, Surface> = body.faces.associateWith(move::surfaceOf)

    /** Corners of four faces whose offsets do not meet at one point: they split in two ([CornerSplits]). */
    private val unmet = HashSet<Vertex>()

    /**
     * Corners of three faces whose offsets no longer meet, and why: the edge between two of them has closed up, as the
     * arc a chamfer's cone ends on at a flat face that stays, once the cone moved in comes to its point below that
     * face. An edge with such a corner at each end is given up for the one between the faces at its ends ([EdgeFlips]).
     */
    private val lost = HashMap<Vertex, FailureException>()

    private val vertices: Map<Vertex, Vertex> = body.vertices.associateWith { vertex ->
        val changing = move.closing && depth < LEVELS
        when {
            changing && facesAt.getValue(vertex).size == CornerSplits.SPLIT ->
                outcomeOf { meeting(vertex) }.orNull()?.let(::Vertex) ?: Vertex(vertex.position).also { unmet += vertex }
            changing && facesAt.getValue(vertex).size == CORNER -> try {
                Vertex(meeting(vertex))
            } catch (refused: FailureException) {
                Vertex(vertex.position).also { lost[vertex] = refused }
            }
            else -> Vertex(meeting(vertex))
        }
    }

    /** The edges whose moved curve runs from their end to their start: a curve that cannot be turned round is kept as found. */
    private val backwards = HashSet<Edge>()

    private val edges: Map<Edge, Edge> by lazy { body.edges.associateWith(::moved) }

    fun result(): Body {
        if (body.isEmpty) {
            fail(
                FailureKind.INVALID_INPUT,
                "the move closes every face up and leaves nothing of the volume",
                remedy = "use a smaller distance",
            )
        }
        val change = change() ?: return placed()
        return outcomeOf { Resurfacing(change.body(), move, tolerance, rename, depth + 1).result() }.orNull()
            ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, change.refusal, change.at, change.faces)
    }

    /** A change in how the faces meet that the move brings, the body with it made, and what is said where it cannot be. */
    private class Change(val refusal: String, val at: List<Vec3>, val faces: List<FaceName>, val body: () -> Body)

    /**
     * The first change the move brings to how the body's faces meet, the rest found once it is made: corners whose faces
     * no longer meet at one point split; flat faces the move closes up, found by where the corners now lie, are taken
     * out; short edges whose corners have passed each other while no face closed are given up, their faces parting and
     * the faces at their ends meeting between them. None where the faces meet as they did.
     */
    private fun change(): Change? {
        val changing = move.closing && depth < LEVELS
        val settled = unmet.isEmpty() && lost.isEmpty()
        val shut = if (changing && settled) flatFacesClosed() else emptySet()
        val flips = if (changing && settled && shut.isEmpty()) flipping() else emptyList()
        return when {
            unmet.isNotEmpty() -> Change(
                UNMET,
                unmet.map { it.position },
                unmet.flatMap { facesAt.getValue(it) }.map { it.name }.distinct(),
            ) { CornerSplits(body, unmet, ::splitCorner).result() }
            lost.isNotEmpty() -> Change(
                UNMET,
                lost.keys.map { it.position },
                lost.keys.flatMap { facesAt.getValue(it) }.map { it.name }.distinct(),
            ) { EdgeFlips(body, closedUp(), ::meetingOf).result() }
            // Where what is left does not move either, the move has turned the body inside out, not closed a face of it.
            shut.isNotEmpty() -> Change(CLOSES, listOf(shut.first().bounds.center), shut.map { it.name }) {
                Collapse(body, shut) { _, edge -> !turned(edge) }.result()
            }
            flips.isNotEmpty() -> Change(
                CLOSES,
                flips.map {
                    it.midpoint
                },
                flips.flatMap { facesOf.getValue(it) }.map { it.name }.distinct(),
            ) {
                EdgeFlips(body, flips, ::meetingOf).result()
            }
            else -> null
        }
    }

    /** The body's faces on their moved surfaces, between their moved edges, checked. */
    private fun placed(): Body {
        val moved = Body(
            body.faces.map { face ->
                Face(
                    surfaces.getValue(face),
                    face.forward,
                    face.loops.map { loop ->
                        Loop(loop.coedges.map { Coedge(edges.getValue(it.edge), it.forward != (it.edge in backwards)) })
                    },
                    rename(face.name),
                    face.origins.map(rename).toSet(),
                )
            },
        )
        val findings = BodyCheck.findings(moved, tolerance)
        if (findings.isNotEmpty() || MassProperties.of(moved).volume <= 0.0) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                CLOSES,
                listOfNotNull(findings.firstOrNull()?.at),
                findings.flatMap { it.faces },
            )
        }
        return moved
    }

    /**
     * The edges that have closed up between corners that are [lost]: each with a lost corner at both ends, its two
     * faces' offsets no longer meeting near it, one [EdgeFlips.flippable] allows, no two sharing a corner. A lost
     * corner on none of them is refused as it was found.
     */
    private fun closedUp(): List<Edge> {
        val taken = HashSet<Vertex>()
        val edges = body.edges.filter { edge ->
            edge.startVertex in lost && edge.endVertex in lost && EdgeFlips.flippable(edge, facesOf, facesAt) && apart(edge) &&
                taken.none { it === edge.startVertex || it === edge.endVertex } && taken.addAll(listOf(edge.startVertex, edge.endVertex))
        }
        lost.entries.firstOrNull { it.key !in taken }?.let { throw it.value }
        return edges
    }

    /** Whether the offsets of [edge]'s two faces no longer meet near it: steps towards both from its middle end on neither. */
    private fun apart(edge: Edge): Boolean {
        val moved = facesOf.getValue(edge).map(surfaces::getValue)
        val nearest = settled(moved, edge.midpoint)
        return moved.any { abs(it.signedDistance(nearest)) > tolerance.linear }
    }

    /**
     * The edges to flip ([EdgeFlips]): those whose moved corners have passed each other and that [EdgeFlips.flippable]
     * allows, no two sharing a corner.
     */
    private fun flipping(): List<Edge> {
        val taken = HashSet<Vertex>()
        return body.edges.filter { edge ->
            turned(edge) && EdgeFlips.flippable(edge, facesOf, facesAt) &&
                taken.none { it === edge.startVertex || it === edge.endVertex } && taken.addAll(listOf(edge.startVertex, edge.endVertex))
        }
    }

    /**
     * Where [faces] meet, unmoved and moved: found from [edge]'s middle, and from between its moved corners.
     */
    private fun meetingOf(faces: List<Face>, edge: Edge): Pair<Vec3, Vec3> {
        val moved = (vertices.getValue(edge.startVertex).position + vertices.getValue(edge.endVertex).position) / 2.0
        return meetingOf(faces.map { it.surface }, edge.midpoint) to meetingOf(faces.map(surfaces::getValue), moved)
    }

    private fun meetingOf(on: List<Surface>, near: Vec3): Vec3 {
        val meets = { at: Vec3 -> on.all { abs(it.signedDistance(at)) <= tolerance.linear } }
        // Two of them may touch along a line, as a flat face along a cone, which the third crosses at the cone's point:
        // steps towards where all three meet stall beside that line, so the point is taken on it.
        return settled(on, near).takeIf(meets) ?: onTouching(on, near)?.takeIf(meets)
            ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "the faces round a corner do not meet at one point", listOf(near))
    }

    /** Gauss–Newton steps from [start] towards where [moved] all meet. */
    private fun settled(moved: List<Surface>, start: Vec3): Vec3 = (0 until MEETING_STEPS).fold(start) { q, _ ->
        q - leastSquares(moved.map { it.gradient(q) }, moved.map { it.signedDistance(q) })
    }

    /** Whether [edge]'s moved corners have passed each other: it now runs the other way, or has no length left. */
    private fun turned(edge: Edge): Boolean {
        val now = vertices.getValue(edge.endVertex).position - vertices.getValue(edge.startVertex).position
        return !edge.isClosed && (now dot way(edge)) <= tolerance.linear
    }

    /**
     * The way [edge] runs, as a unit vector: its curve's at the middle of its span, which for an edge on a line or an
     * arc is the way from its start to its end. An edge a flip has made ([EdgeFlips]) runs the way it runs once moved,
     * though its corners, which stand where its faces meet unmoved, lie the other way round.
     */
    private fun way(edge: Edge): Vec3 = edge.curve.derivative((edge.start + edge.end) / 2).normalized()

    /**
     * The chamfer-like faces the move closes up, flat or on a cone: some of their edges' corners have passed each other,
     * and too few are left that have not to bound anything. A chamfer narrower than an offset can hold closes so, its
     * two long edges left; a corner's facet with none. A chamfer round a hole or a boss is a band between two edges that
     * each close on themselves, with no corner to pass another along an edge: it has closed where the two edges' own
     * corners have passed each other across it.
     */
    private fun flatFacesClosed(): Set<Face> = body.faces.filter { face ->
        val chamfer = face.surface is Plane || face.surface is Cone
        val band = face.loops.size == 2 && face.loops.all { it.coedges.size == 1 && it.coedges.single().edge.isClosed }
        when {
            !chamfer -> false
            band -> passed(face.loops.first().coedges.single().startVertex, face.loops.last().coedges.single().startVertex)
            else -> face.loops.size == 1 && face.edges.any(::turned) && face.edges.count { !turned(it) } <= 2
        }
    }.toSet()

    /** Whether the moved [from] and [to] have passed each other, or met. */
    private fun passed(from: Vertex, to: Vertex): Boolean {
        val was = to.position - from.position
        val now = vertices.getValue(to).position - vertices.getValue(from).position
        return (now dot was) <= tolerance.linear * was.length
    }

    /**
     * Where [vertex]'s faces' offsets meet: first the least move that puts it on each face's moved tangent plane, which
     * is where they meet when they are planes and moves it along the shared normal where they meet smoothly, then
     * Gauss–Newton steps on the moved surfaces themselves.
     */
    private fun meeting(vertex: Vertex): Vec3 = meeting(facesAt.getValue(vertex), vertex.position)

    /**
     * Where [three] faces of a corner that splits now meet, found from the corner they share, and whether the corner's
     * [fourth] face, moved, keeps that point, judged by its whole surface; null where they do not meet.
     */
    private fun splitCorner(three: List<Face>, fourth: Face): Pair<Vec3, Boolean>? {
        val corner = facesAt.entries.first { (vertex, faces) -> vertex in unmet && faces.containsAll(three + fourth) }.key
        val moved = three.map(surfaces::getValue)
        val on = { at: Vec3 -> moved.all { abs(it.signedDistance(at)) <= tolerance.linear } }
        // Two of them may touch along a line, as a flat face along a cone, which the third crosses: steps towards where
        // all three meet stall beside that line, so the point is taken on it.
        val found = outcomeOf { meeting(three, corner.position) }.orNull() ?: onTouching(moved, corner.position)?.takeIf(on) ?: return null
        val outside = surfaces.getValue(fourth).signedDistance(found) * if (fourth.forward) 1.0 else -1.0
        return found to (outside <= tolerance.linear)
    }

    /** Where the offsets of [faces], which meet at [p], now meet. */
    private fun meeting(faces: List<Face>, p: Vec3): Vec3 {
        val normals = faces.map { it.normalAt(p) }
        val distances = faces.map(move::distanceOf)
        val start = p + leastSquares(normals, distances)
        val moved = faces.map(surfaces::getValue)
        // Faces that all meet smoothly here and move alike carry the corner straight along their shared normal: steps
        // towards where their offsets meet would crawl along the curve those touch on and stop beside it.
        val carried = p + normals.first() * distances.first()
        val together = normals.all { it.distanceTo(normals.first()) <= SMOOTH } &&
            distances.all { abs(it - distances.first()) <= tolerance.linear } &&
            moved.all { abs(it.signedDistance(carried)) <= tolerance.linear }
        if (together) return carried
        val stepped = settled(moved, start)
        // Two faces that met smoothly before and still do, as a side and a fillet beside it: the steps settle on both
        // within the tolerance, but only roughly along the line they touch on. The corner is moved along that line to
        // where the third face crosses it, if that is a small move and lands on every face.
        val settled = { at: Vec3 -> moved.all { abs(it.signedDistance(at)) <= tolerance.linear } }
        val found = touchingMeeting(normals, moved, stepped, carried, smoothToo = false)
            // A try only: where the line they touch on cannot be found, the corner stays where the steps settled.
            ?: runCatching { touchingMeeting(normals, moved, stepped, carried, smoothToo = true) }.getOrNull()
                ?.takeIf { it.distanceTo(stepped) <= NUDGE && settled(it) }
            ?: stepped
        if (moved.any { abs(it.signedDistance(found)) > tolerance.linear }) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, UNMET, listOf(p))
        }
        return found
    }

    /**
     * The corner where two of the [moved] surfaces, which crossed before the move ([normals] apart), now touch near
     * [near]: steps towards it slow to a crawl along the line they touch on, so it is taken on that line itself, where
     * the first other surface crosses it. [start] is where the corner would lie had its faces only been carried along
     * their normals. With [smoothToo], two that met smoothly before and still touch count as well. Null where no two
     * of them touch so.
     */
    private fun touchingMeeting(normals: List<Vec3>, moved: List<Surface>, near: Vec3, start: Vec3, smoothToo: Boolean): Vec3? {
        val gradients = moved.map { it.gradient(near) }
        // Two that met smoothly before may stand here too: where a face between them and a third closed up, the corner
        // starts beside the line they touch on, and the steps towards it have stopped short of the surfaces.
        val apart = (near - start).length > tolerance.linear && moved.any { abs(it.signedDistance(near)) > tolerance.linear }
        val pair = moved.indices.flatMap { i -> (i + 1 until moved.size).map { i to it } }.firstOrNull { (i, j) ->
            val crossed = (normals[i] cross normals[j]).length > SMOOTH
            (crossed || apart || smoothToo) && (gradients[i] cross gradients[j]).length <= NEAR_TOUCHING
        }
        val other = moved.indices.firstOrNull { it != pair?.first && it != pair?.second }?.let(moved::get)
        return if (pair == null || other == null) {
            null
        } else {
            touchingLine(moved[pair.first], moved[pair.second], near)?.let { line ->
                val at = (0 until MEETING_STEPS).fold(line.parameter(near)) { t, _ ->
                    val slope = other.gradient(line.point(t)) dot line.derivative(t)
                    if (slope == 0.0) t else t - other.signedDistance(line.point(t)) / slope
                }
                line.point(at)
            }
        }
    }

    /** Where the third of [moved] crosses the curve along which the other two touch, nearest [near]; null where no two touch. */
    private fun onTouching(moved: List<Surface>, near: Vec3): Vec3? = moved.indices.firstNotNullOfOrNull { third ->
        val (a, b) = moved.filterIndexed { index, _ -> index != third }
        val other = moved[third]
        runCatching { touchingLine(a, b, near) }.getOrNull()?.let { line ->
            val at = (0 until MEETING_STEPS).fold(line.parameter(near)) { t, _ ->
                val slope = other.gradient(line.point(t)) dot line.derivative(t)
                if (slope == 0.0) t else t - other.signedDistance(line.point(t)) / slope
            }
            line.point(at)
        }
    }

    /** The curve [first] and [second] touch along nearest [near], if they touch. */
    private fun touchingLine(first: Surface, second: Surface, near: Vec3): Curve? {
        val reach = body.bounds.size.length
        val region = Aabb(near - Vec3(reach, reach, reach), near + Vec3(reach, reach, reach))
        val shared = (intersect(first, second, tolerance, region) as? SurfaceIntersection.Curves)?.touching.orEmpty()
        return shared.minByOrNull { it.point(it.parameter(near)).distanceTo(near) }
    }

    /** [edge] moved: on its faces' offsets, between its moved vertices, running the way it ran. */
    private fun moved(edge: Edge): Edge {
        val (a, b) = facesOf.getValue(edge).let { it.first() to it.last() }
        val (start, end) = vertices.getValue(edge.startVertex) to vertices.getValue(edge.endVertex)
        val middle = edge.midpoint
        val normal = a.normalAt(middle)
        val smooth = normal.distanceTo(b.normalAt(middle)) <= SMOOTH
        val (curve, from, to) = if (smooth) {
            spanOf(move.smooth(edge, a, b, start.position, end.position), start.position, end.position, edge.isClosed)
        } else {
            met(edge, a, b, start.position, end.position)
        }
        val (first, last) = if (edge in backwards) end to start else start to end
        if (curve.point(from).distanceTo(first.position) > tolerance.linear * ENDS ||
            curve.point(to).distanceTo(last.position) > tolerance.linear * ENDS
        ) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, "an edge's offset misses its corners' offsets", listOf(middle))
        }
        return Edge(curve, from, to, first, last)
    }

    /** Where faces [a] and [b]'s offsets meet near [edge], from [start] to [end], running the way [edge] ran. */
    private fun met(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Triple<Curve, Double, Double> {
        val (first, second) = surfaces.getValue(a) to surfaces.getValue(b)
        val middle = (0 until MEETING_STEPS).fold(edge.midpoint) { q, _ ->
            q - leastSquares(listOf(first.gradient(q), second.gradient(q)), listOf(first.signedDistance(q), second.signedDistance(q)))
        }
        val reach = edge.bounds.size.length + start.distanceTo(edge.startVertex.position) + end.distanceTo(edge.endVertex.position) +
            tolerance.linear
        val region = Aabb.of(listOf(start, end, middle)).let {
            Aabb(it.min - Vec3(reach, reach, reach), it.max + Vec3(reach, reach, reach))
        }
        val meeting = intersect(first, second, tolerance, region) as? SurfaceIntersection.Curves
        val curves = meeting?.curves.orEmpty()
        // Along a curve the two only touch on, the steps towards a middle point crawl and stop short: its ends place it.
        val miss = { curve: Curve ->
            val placed = if (curve in meeting?.touching.orEmpty()) listOf(start, end) else listOf(start, end, middle)
            placed.maxOf { curve.point(curve.parameter(it)).distanceTo(it) }
        }
        // Two round faces of one radius whose axes cross meet in two curves that cross each other, as two fillets at a
        // corner do: once little is left of their radius the two lie close together, and the steps towards a middle
        // point may end on the other one. An open edge's curve is the one through both its corners; the middle only
        // chooses between several of those, and places a closed edge, which has no two corners.
        val through = { curve: Curve -> listOf(start, end).maxOf { curve.point(curve.parameter(it)).distanceTo(it) } }
        val reached = curves.filter { curve -> (if (edge.isClosed) miss(curve) else through(curve)) <= tolerance.linear * ENDS }
        val found = reached.minByOrNull(miss) ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "where two faces' offsets meet near an edge was not found",
            listOf(edge.midpoint),
        )
        val runs = way(edge)
        if (!edge.isClosed && ((end - start) dot runs) <= 0.0) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                CLOSES,
                listOf(start),
            )
        }
        // An open edge runs from its start to its end; a closed one round the way it ran before.
        val along = when {
            edge.isClosed -> runsAlong(found, edge, middle)
            found.period != null -> shorterBy(found, start, end, middle)
            else -> (found.derivative(found.parameter(middle)) dot runs) >= 0.0
        }
        val curve = if (along) found else reversed(found)
        if (curve == null) {
            // It runs the other way and has no turned form: the edge keeps it and runs from its end to its start.
            backwards += edge
            return spanOf(found, end, start, edge.isClosed)
        }
        return spanOf(curve, start, end, edge.isClosed)
    }

    /**
     * Whether [curve], which closes on itself, runs from [start] to [end] past [middle] as it is, rather than the other
     * way round: of its two arcs between them, the one whose own middle lies nearer [middle]. The steps towards [middle]
     * may stop a little past an end of the arc, where the curve's direction says nothing of which arc it is.
     */
    private fun shorterBy(curve: Curve, start: Vec3, end: Vec3, middle: Vec3): Boolean {
        val period = checkNotNull(curve.period)
        val from = curve.parameter(start)
        val onward = wrapped(curve.parameter(end) - from, 0.0, period)
        val (ahead, behind) = curve.point(from + onward / 2) to curve.point(from - (period - onward) / 2)
        return ahead.distanceTo(middle) <= behind.distanceTo(middle)
    }

    /** Whether closed [curve] runs round the way [edge] did, judged at its point nearest [at]. */
    private fun runsAlong(curve: Curve, edge: Edge, at: Vec3): Boolean =
        (curve.derivative(curve.parameter(at)) dot edge.curve.derivative(edge.parameterOf(at))) >= 0.0

    /**
     * [curve] from [start] to [end], or once round from [start] for a closed edge, by its parameters.
     *
     * A branch that comes back to the touching point it left has that point at both ends of its span, and nothing
     * about the point says which is meant. An edge runs the way its curve's parameter does, so an end of it that lies
     * there is the branch's start where the edge starts and the branch's end where the edge ends: by the other the edge
     * would run the long way round the loop, and backwards.
     */
    private fun spanOf(curve: Curve, start: Vec3, end: Vec3, closed: Boolean): Triple<Curve, Double, Double> {
        val from = curve.parameter(start)
        val period = curve.period
        val to = when {
            closed -> from + checkNotNull(period) { "a closed edge's curve has a period" }
            period != null -> from + wrapped(curve.parameter(end) - from, 0.0, period)
            else -> curve.parameter(end)
        }
        val loop = (curve as? TouchingBranch)?.takeIf { !closed && it.point(0.0).distanceTo(it.point(it.span)) <= tolerance.linear }
            ?: return Triple(curve, from, to)
        val joint = loop.point(0.0)
        val there = { p: Vec3 -> p.distanceTo(joint) <= tolerance.linear * ENDS }
        return when {
            there(start) && !there(end) -> Triple(curve, 0.0, to)
            there(end) && !there(start) -> Triple(curve, from, loop.span)
            else -> Triple(curve, from, to)
        }
    }

    /** [curve] run the other way, its parameter negated: a line, a circle or an ellipse; null for any other. */
    private fun reversed(curve: Curve): Curve? = when (curve) {
        is Line -> Line(curve.origin, -curve.direction)
        is Circle -> Circle(Frame(curve.frame.origin, curve.frame.x, -curve.frame.y), curve.radius)
        is Ellipse -> Ellipse(Frame(curve.frame.origin, curve.frame.x, -curve.frame.y), curve.major, curve.minor)
        else -> null
    }

    private companion object {
        /** How far apart two unit normals may be for their faces to meet smoothly. */
        const val SMOOTH = SMOOTH_NORMALS
        const val MEETING_STEPS = 12

        const val CLOSES = "an offset that closes faces up or turns them inside out is not built yet"
        const val UNMET = "the offsets of the faces round a corner do not meet at one point"

        /** The faces at a plain corner. */
        const val CORNER = 3

        /** How many times at most the faces that close and the edges that flip are found again, a level each. */
        const val LEVELS = 8

        /** How near parallel, as a sine, two surfaces' normals are where a move has brought them to touch. */
        const val NEAR_TOUCHING = 1e-2

        /** How far, in millimetres, a corner settled on two touching faces may be moved along the line they touch on. */
        const val NUDGE = 1e-3

        /** How far, in tolerances, an edge's offset may pass from its corners' offsets. */
        const val ENDS = 10.0
    }
}

/**
 * The least-squares δ with each `rows[i] · δ = values[i]`, the smallest where they leave a choice: by the normal
 * equations, a whisker of the identity added so a direction no row fixes stays where it was.
 */
private fun leastSquares(rows: List<Vec3>, values: List<Double>): Vec3 {
    val normal = rows.fold(Matrix3(Vec3(WHISKER, 0.0, 0.0), Vec3(0.0, WHISKER, 0.0), Vec3(0.0, 0.0, WHISKER))) { sum, row ->
        sum + Matrix3.outer(row, row)
    }
    val right = rows.zip(values).fold(Vec3.ZERO) { sum, (row, value) -> sum + row * value }
    val (a, b, c) = Triple(normal.row0, normal.row1, normal.row2)
    val determinant = a dot (b cross c)
    return ((b cross c) * right.x + (c cross a) * right.y + (a cross b) * right.z) / determinant
}

private const val WHISKER = 1e-12

/** How far apart two unit normals may be for their faces to meet smoothly. */
internal const val SMOOTH_NORMALS = 1e-6
