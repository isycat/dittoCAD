package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.boundedArea
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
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
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.hessian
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
import dittocad.kernel.topology.over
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

    /** Whether the body the move makes is a step on the way to the one asked for, passed through and not kept. */
    val onItsWay: Boolean get() = false

    /** [edge]'s curve where its faces [a] and [b] meet smoothly, moved with them to run [start] to [end]. */
    fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve

    /** Where the move takes [p], a corner of [faces], with one of them it carries whole; null where it carries none so. */
    fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? = null

    /** [edge]'s curve carried whole with its faces [a] and [b]; null where the two meet anew. */
    fun curveCarried(edge: Edge, a: Face, b: Face): Curve? = null
}

/**
 * [whole] with each face on the surface [move] gives it, its topology kept but for the faces the move closes up, which
 * are taken out first: each vertex where its faces' new surfaces
 * meet, each edge where its two faces meet at an angle on where their new surfaces meet near it, and each edge where they
 * meet smoothly as [move] carries it, each spanned between its moved corners and running the way it ran. The faces are
 * named by [rename]. A move that would close a flat face up or turn a face inside out is not built yet.
 *
 * What the move leaves where it was is kept as it is, and nothing is asked of it: a corner whose faces all keep their
 * surfaces, an edge between two such corners, a face of such edges. An edge whose faces stay and whose corner moves, as
 * one that runs into the moved face, keeps its curve between its moved corners where the curve reaches them.
 */
internal class Resurfacing(
    whole: Body,
    private val move: SurfaceMove,
    asked: Tolerance,
    private val rename: (FaceName) -> FaceName = { it },
    private val depth: Int = 0,
) {
    /** The resolution the body is worked on at: a file's solid at its own, so that its looseness is not taken for the move's fault. */
    private val tolerance: Tolerance = asked.over(whole)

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

    /** Whether the move leaves [face] on its surface. */
    private fun stays(face: Face): Boolean = surfaces.getValue(face) == face.surface

    private val vertices: Map<Vertex, Vertex> = body.vertices.associateWith { vertex ->
        val changing = move.closing && depth < LEVELS
        when {
            facesAt.getValue(vertex).all(::stays) -> vertex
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
        return when (val changed = outcomeOf { Resurfacing(change.body(), move, tolerance, rename, depth + 1).result() }) {
            is Outcome.Done -> changed.value
            // What stopped the body once the change was made is said with it, and where: of changes made one inside
            // another, the first, and what the last of them ran into.
            is Outcome.Failed -> changed.failure.let { inner ->
                if (inner.message.startsWith(WallCrossings.RUN_INTO)) throw FailureException(inner)
                val found = generateSequence(inner.message) { said ->
                    REFUSALS.firstNotNullOfOrNull { refusal -> said.removePrefix("$refusal: ").takeIf { it != said } }
                }.last()
                val said = if (found in REFUSALS) change.refusal else "${change.refusal}: $found"
                fail(FailureKind.UNSUPPORTED_GEOMETRY, said, (change.at + inner.at).distinct(), (change.faces + inner.faces).distinct())
            }
        }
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
                val named = rename(face.name) to face.origins.map(rename).toSet()
                if (stays(face) && face.edges.all { edges.getValue(it) === it } && named == face.name to face.origins) {
                    face
                } else {
                    val loops = face.loops.map { loop ->
                        Loop(loop.coedges.map { Coedge(edges.getValue(it.edge), it.forward != (it.edge in backwards)) })
                    }
                    Face(surfaces.getValue(face), face.forward, loops, named.first, named.second)
                }
            },
        )
        // Where every face moves as one, edges that cross are a change in how the faces meet, found for what it is.
        if (!move.closing && !move.onItsWay) crossed()?.let { fail(FailureKind.UNSUPPORTED_GEOMETRY, CLOSES, listOf(it)) }
        val findings = BodyCheck.findings(moved, tolerance)
        if (findings.isNotEmpty() || MassProperties.of(moved).volume <= 0.0) {
            // Two faces that have run into each other across a face that stays where it is, as one a shell is opened
            // through, are named: a shell says of them that its walls merge. Across a face that moves, edges that cross
            // may as well be that face closing up, and it is said as the check found it.
            val across = WallCrossings(tolerance).of(moved)?.takeIf { met ->
                val was = body.faces[moved.faces.indexOf(met.on)]
                move.distanceOf(was) == 0.0 && standsAsItStood(met.on, was)
            }
            across?.let { met ->
                val (one, other) = met.walls.map { it.name }
                val said = "${WallCrossings.RUN_INTO}: $one meets $other, and a body whose faces merge is not built yet"
                fail(FailureKind.UNSUPPORTED_GEOMETRY, said, listOf(met.at), listOf(one, other))
            }
            // What the check found of the moved body is said, and where: it is what there is to look at.
            val found = findings.firstOrNull()?.message ?: "it encloses no volume"
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "$CLOSES: with its faces moved, $found",
                listOfNotNull(findings.firstOrNull()?.at),
                findings.flatMap { it.faces }.distinct(),
            )
        }
        return moved
    }

    /**
     * Where a moved edge is crossed by another edge of one of its faces that shares no corner with it: the face's
     * boundary would cross itself there, as a floor's does once raised past the low side of a slanted rim above it,
     * where no corner passes another to say so. The edge lies where its two faces meet at an angle, so an edge of one
     * that crosses it passes through the other's surface on it.
     */
    private fun crossed(): Vec3? = body.edges.asSequence().filter { edges.getValue(it) !== it }
        .map { edge -> edge to facesOf.getValue(edge).let { it.first() to it.last() } }
        .filter { (edge, faces) -> faces.first !== faces.second && !smoothAlong(edge, faces.first, faces.second) }
        .firstNotNullOfOrNull { (edge, faces) ->
            listOf(faces, faces.second to faces.first).firstNotNullOfOrNull { (on, through) ->
                on.edges.firstNotNullOfOrNull { crossingOf(it, edge, surfaces.getValue(through)) }
            }
        }

    /**
     * Where [other], moved, passes through [surface] on moved [edge], with which it shares no corner: from one side of
     * the surface to the other, read [BESIDE] tolerances either side of where it meets it. One that touches it there
     * and turns back does not cross.
     */
    private fun crossingOf(other: Edge, edge: Edge, surface: Surface): Vec3? {
        val (crossing, met) = edges.getValue(other) to edges.getValue(edge)
        val apart = other !== edge && listOf(other.startVertex, other.endVertex).none { it === edge.startVertex || it === edge.endVertex }
        if (!apart || !crossing.bounds.overlaps(met.bounds, tolerance.linear)) return null
        val side = { t: Double -> surface.signedDistance(crossing.curve.point(t)) }
        return curveSurfaceContact(crossing.curve, crossing.start, crossing.end, surface, tolerance).parameters.firstOrNull { t ->
            val beside = tolerance.linear * BESIDE / crossing.curve.derivative(t).length
            met.passing(crossing.curve.point(t), tolerance.linear) != null && side(t - beside) * side(t + beside) < 0.0
        }?.let(crossing.curve::point)
    }

    /**
     * Whether flat [moved], two of whose edges cross, stands as [was] stood: each of its loops still runs the way
     * round it ran, bounding area of the sign it bounded. Then two faces that were apart have run into each other
     * across it, as the walls of a hole and of a side do. A loop turned inside out is a face that has closed up, its
     * sides having passed each other, which is a change in how the faces meet and no meeting of walls.
     */
    private fun standsAsItStood(moved: Face, was: Face): Boolean = moved.loops.indices.all { index ->
        val area = { face: Face -> Face(face.surface, face.forward, listOf(face.loops[index]), face.name).boundedArea() }
        (area(moved) > 0.0) == (area(was) > 0.0)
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
        // A corner of a face carried whole goes with it, where the faces that stay run on along the move.
        move.cornerCarried(faces, p)?.takeIf { at -> moved.all { abs(it.signedDistance(at)) <= tolerance.linear } }?.let { return it }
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
        // Past the border of a B-spline its slope is carried on along the face beside it: the steps may stop anywhere
        // out there, on every surface and off the face, and the line the two touch on is then all that places the corner.
        val off = moved.any { it.beyond(stepped) > tolerance.linear }
        val found = touchingMeeting(normals, moved, stepped, carried, smoothToo = false)
            // A try only: where the line they touch on cannot be found, the corner stays where the steps settled.
            ?: runCatching { touchingMeeting(normals, moved, stepped, carried, smoothToo = true) }.getOrNull()
                ?.takeIf { (off || it.distanceTo(stepped) <= NUDGE) && settled(it) }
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
        if (first is BSplineSurface || second is BSplineSurface) return edgeBetween(first, second, near)
        val reach = body.bounds.size.length
        val region = Aabb(near - Vec3(reach, reach, reach), near + Vec3(reach, reach, reach))
        val shared = (intersect(first, second, tolerance, region) as? SurfaceIntersection.Curves)?.touching.orEmpty()
        return shared.minByOrNull { it.point(it.parameter(near)).distanceTo(near) }
    }

    /**
     * The curve of the edge nearest [near] between two faces that stay on [first] and [second], one of them a B-spline.
     * A B-spline a file brings ends where its face does, and past that rim its slope is carried on, along the face
     * beside it: the two lie on each other all the way out and touch along no one line a search of the surfaces could
     * settle on. The line is the edge the file drew between them; where a move parts the two there is none.
     */
    private fun edgeBetween(first: Surface, second: Surface, near: Vec3): Curve? = body.edges
        .filter { edge -> facesOf.getValue(edge).map { it.surface }.let { on -> on.any { it === first } && on.any { it === second } } }
        .minByOrNull { it.curve.point(it.curve.parameter(near)).distanceTo(near) }
        ?.curve

    /** [edge] moved: on its faces' offsets, between its moved vertices, running the way it ran. */
    private fun moved(edge: Edge): Edge {
        val (a, b) = facesOf.getValue(edge).let { it.first() to it.last() }
        val (start, end) = vertices.getValue(edge.startVertex) to vertices.getValue(edge.endVertex)
        val staying = stays(a) && stays(b)
        if (staying && start === edge.startVertex && end === edge.endVertex) return edge
        val middle = edge.midpoint
        val (curve, from, to) = (if (staying) kept(edge, start.position, end.position) else null)
            ?: carried(edge, a, b, start.position, end.position)
            ?: met(edge, a, b, start.position, end.position)
        val (first, last) = if (edge in backwards) end to start else start to end
        if (curve.point(from).distanceTo(first.position) > tolerance.linear * ENDS ||
            curve.point(to).distanceTo(last.position) > tolerance.linear * ENDS
        ) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, "an edge's offset misses its corners' offsets", listOf(middle))
        }
        return Edge(curve, from, to, first, last)
    }

    private fun smoothAlong(edge: Edge, a: Face, b: Face): Boolean = smoothAlong(edge, a, b, tolerance)

    /**
     * [edge]'s curve as the move carries it from [start] to [end]: whole with both its faces [a] and [b], or along the
     * line they meet smoothly on; null where they cross and meet anew.
     */
    private fun carried(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Triple<Curve, Double, Double>? =
        (move.curveCarried(edge, a, b) ?: if (smoothAlong(edge, a, b)) move.smooth(edge, a, b, start, end) else null)
            ?.let { spanOf(it, start, end, edge.isClosed) }

    /**
     * [edge]'s own curve from [start] to [end], the way it ran; null where the curve does not reach both, or they have
     * passed each other. A closed edge on a curve that does not repeat, as a file's B-spline, keeps its span where its
     * corner stays.
     */
    private fun kept(edge: Edge, start: Vec3, end: Vec3): Triple<Curve, Double, Double>? = if (edge.isClosed && edge.curve.period == null) {
        Triple(edge.curve, edge.start, edge.end).takeIf { start.distanceTo(edge.startVertex.position) <= tolerance.linear }
    } else {
        spanOf(edge.curve, start, end, edge.isClosed).takeIf { (curve, from, to) ->
            from < to && curve.point(from).distanceTo(start) <= tolerance.linear && curve.point(to).distanceTo(end) <= tolerance.linear
        }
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
            else -> runsLike(found, edge, start, end) ?: when {
                found.period != null -> shorterBy(found, start, end, middle)
                else -> (found.derivative(found.parameter(middle)) dot runs) >= 0.0
            }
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
     * Whether [found] runs from [start] to [end] the way [edge] runs between its own ends: by its direction at each of
     * them against the edge's there, the two together. Faces that move keep near the direction they had at each point,
     * so where two of them meet runs as it ran, at an edge's ends as anywhere. A point between the ends does not serve:
     * found by steps from the edge's old middle, it may lie past an end of what little the move leaves of the edge,
     * where the curve has turned away, as a crease round an upright with a fifth of a millimetre left of its rounding.
     * An end at the point a branch leaves and comes back to says nothing, the branch having two directions there; null
     * where both ends lie there.
     */
    private fun runsLike(found: Curve, edge: Edge, start: Vec3, end: Vec3): Boolean? {
        val joint = (found as? TouchingBranch)?.takeIf { it.point(0.0).distanceTo(it.point(it.span)) <= tolerance.linear }?.point(0.0)
        val ends = listOf(start to edge.start, end to edge.end)
            .filter { (at, _) -> joint == null || at.distanceTo(joint) > tolerance.linear * ENDS }
        if (ends.isEmpty()) return null
        return ends.sumOf { (at, t) -> found.derivative(found.parameter(at)).normalized() dot edge.curve.derivative(t).normalized() } >= 0.0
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
            closed -> from + (period ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, UNCLOSED, listOf(start)))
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

        /** How many tolerances either side of where an edge meets a surface its side of the surface is read. */
        const val BESIDE = 1e3
        const val UNCLOSED = "a closed edge moved onto a curve that does not close on itself is not built yet"
        const val UNMET = "the offsets of the faces round a corner do not meet at one point"

        /** What a change in how the faces meet is refused as, where it cannot be made. */
        val REFUSALS = listOf(CLOSES, UNMET)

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
 * Whether [a] and [b] meet smoothly along [edge]: at its middle their normals are one, or lie so near that either
 * surface moved by less than the resolution would touch the other and not cross it, as a file's fillet meets the
 * face it runs out on. Surfaces that cross at a small angle and bend apart across the edge lie within the angle's
 * square over twice that bend of each other between their two crossings. A surface whose bend is not known crosses.
 */
internal fun smoothAlong(edge: Edge, a: Face, b: Face, tolerance: Tolerance): Boolean {
    val middle = edge.midpoint
    val (first, second) = a.normalAt(middle) to b.normalAt(middle)
    val apart = first.distanceTo(second)
    if (apart <= SMOOTH_NORMALS) return true
    val across = (edge.curve.derivative((edge.start + edge.end) / 2) cross first).normalized()
    val sense = if ((a.surface.gradient(middle) dot b.surface.gradient(middle)) < 0.0) 1.0 else -1.0
    val bend = outcomeOf { abs((a.surface.hessian(middle) + b.surface.hessian(middle) * sense).form(across)) }.orNull() ?: return false
    return apart * apart <= 2.0 * bend * tolerance.linear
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
