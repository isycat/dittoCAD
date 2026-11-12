package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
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
) {
    /** The body without the faces the move closes up, the faces round each brought together ([Collapse]). */
    private val body: Body = Collapse(whole, whole.faces.filter(move::closesUp).toSet()).result()

    private val facesOf: Map<Edge, List<Face>> =
        body.faces.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })

    private val facesAt: Map<Vertex, List<Face>> = body.faces.flatMap { face ->
        face.loops.flatMap { it.coedges }.flatMap { listOf(it.startVertex to face, it.endVertex to face) }
    }.groupBy({ it.first }, { it.second }).mapValues { it.value.distinct() }

    private val surfaces: Map<Face, Surface> = body.faces.associateWith(move::surfaceOf)

    private val vertices: Map<Vertex, Vertex> = body.vertices.associateWith { Vertex(meeting(it)) }

    private val edges: Map<Edge, Edge> by lazy { body.edges.associateWith(::moved) }

    fun result(): Body {
        if (body.isEmpty) {
            fail(
                FailureKind.INVALID_INPUT,
                "the move closes every face up and leaves nothing of the volume",
                remedy = "use a smaller distance",
            )
        }
        // Flat faces the move closes up are found by where the corners now lie, taken out, and the rest moved afresh.
        val shut = if (move.closing) flatFacesClosed() else emptySet()
        if (shut.isNotEmpty()) {
            // Where what is left does not move either, the move has turned the body inside out, not closed a face of it.
            return outcomeOf {
                val without = Collapse(body, shut) { _, edge -> !turned(edge) }.result()
                Resurfacing(without, move, tolerance, rename).result()
            }.orNull() ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "an offset that closes faces up or turns them inside out is not built yet",
                listOf(shut.first().bounds.center),
                shut.map { it.name },
            )
        }
        val moved = Body(
            body.faces.map { face ->
                Face(
                    surfaces.getValue(face),
                    face.forward,
                    face.loops.map { loop -> Loop(loop.coedges.map { Coedge(edges.getValue(it.edge), it.forward) }) },
                    rename(face.name),
                    face.origins.map(rename).toSet(),
                )
            },
        )
        val findings = BodyCheck.findings(moved, tolerance)
        if (findings.isNotEmpty() || MassProperties.of(moved).volume <= 0.0) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "an offset that closes faces up or turns them inside out is not built yet",
                listOfNotNull(findings.firstOrNull()?.at),
                findings.flatMap { it.faces },
            )
        }
        return moved
    }

    /** Whether [edge]'s moved corners have passed each other: it now runs the other way, or has no length left. */
    private fun turned(edge: Edge): Boolean {
        val chord = edge.endVertex.position - edge.startVertex.position
        val now = vertices.getValue(edge.endVertex).position - vertices.getValue(edge.startVertex).position
        return !edge.isClosed && (now dot chord) <= tolerance.linear * chord.length
    }

    /**
     * The flat faces the move closes up: bounded by straight edges, some of whose corners have passed each other, and
     * left with too few that have not to bound anything. A chamfer narrower than an offset can hold closes so, its two
     * long edges left; a corner's triangle with none.
     */
    private fun flatFacesClosed(): Set<Face> = body.faces.filter { face ->
        val straight = face.surface is Plane && face.loops.size == 1 && face.edges.all { it.curve is Line }
        straight && face.edges.any(::turned) && face.edges.count { !turned(it) } <= 2
    }.toSet()

    /**
     * Where [vertex]'s faces' offsets meet: first the least move that puts it on each face's moved tangent plane, which
     * is where they meet when they are planes and moves it along the shared normal where they meet smoothly, then
     * Gauss–Newton steps on the moved surfaces themselves.
     */
    private fun meeting(vertex: Vertex): Vec3 {
        val faces = facesAt.getValue(vertex)
        val p = vertex.position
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
        val stepped = (0 until MEETING_STEPS).fold(start) { q, _ ->
            q - leastSquares(moved.map { it.gradient(q) }, moved.map { it.signedDistance(q) })
        }
        val found = touchingMeeting(normals, moved, stepped, carried) ?: stepped
        if (moved.any { abs(it.signedDistance(found)) > tolerance.linear }) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, "the offsets of the faces round a corner do not meet at one point", listOf(p))
        }
        return found
    }

    /**
     * The corner where two of the [moved] surfaces, which crossed before the move ([normals] apart), now touch near
     * [near]: steps towards it slow to a crawl along the line they touch on, so it is taken on that line itself, where
     * the first other surface crosses it. [start] is where the corner would lie had its faces only been carried along
     * their normals. Null where no two of them have come to touch.
     */
    private fun touchingMeeting(normals: List<Vec3>, moved: List<Surface>, near: Vec3, start: Vec3): Vec3? {
        val gradients = moved.map { it.gradient(near) }
        // Two that met smoothly before may stand here too: where a face between them and a third closed up, the corner
        // starts beside the line they touch on, and the steps towards it have stopped short of the surfaces.
        val apart = (near - start).length > tolerance.linear && moved.any { abs(it.signedDistance(near)) > tolerance.linear }
        val pair = moved.indices.flatMap { i -> (i + 1 until moved.size).map { i to it } }.firstOrNull { (i, j) ->
            ((normals[i] cross normals[j]).length > SMOOTH || apart) && (gradients[i] cross gradients[j]).length <= NEAR_TOUCHING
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
        if (curve.point(from).distanceTo(start.position) > tolerance.linear * ENDS ||
            curve.point(to).distanceTo(end.position) > tolerance.linear * ENDS
        ) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, "an edge's offset misses its corners' offsets", listOf(middle))
        }
        return Edge(curve, from, to, start, end)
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
        val found = curves.minByOrNull(miss)?.takeIf { miss(it) <= tolerance.linear * ENDS } ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "where two faces' offsets meet near an edge was not found",
            listOf(edge.midpoint),
        )
        val chord = edge.endVertex.position - edge.startVertex.position
        if (!edge.isClosed && ((end - start) dot chord) <= 0.0) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "an offset that closes faces up or turns them inside out is not built yet",
                listOf(start),
            )
        }
        // An open edge runs from its start to its end; a closed one round the way it ran before.
        val along = if (edge.isClosed) runsAlong(found, edge, middle) else (found.derivative(found.parameter(middle)) dot chord) >= 0.0
        val curve = if (along) found else reversed(found)
        return spanOf(curve, start, end, edge.isClosed)
    }

    /** Whether closed [curve] runs round the way [edge] did, judged at its point nearest [at]. */
    private fun runsAlong(curve: Curve, edge: Edge, at: Vec3): Boolean =
        (curve.derivative(curve.parameter(at)) dot edge.curve.derivative(edge.parameterOf(at))) >= 0.0

    /** [curve] from [start] to [end], or once round from [start] for a closed edge, by its parameters. */
    private fun spanOf(curve: Curve, start: Vec3, end: Vec3, closed: Boolean): Triple<Curve, Double, Double> {
        val from = curve.parameter(start)
        val period = curve.period
        val to = when {
            closed -> from + checkNotNull(period) { "a closed edge's curve has a period" }
            period != null -> from + wrapped(curve.parameter(end) - from, 0.0, period)
            else -> curve.parameter(end)
        }
        return Triple(curve, from, to)
    }

    /** [curve] run the other way: a line, a circle or an ellipse, its parameter negated. */
    private fun reversed(curve: Curve): Curve = when (curve) {
        is Line -> Line(curve.origin, -curve.direction)
        is Circle -> Circle(Frame(curve.frame.origin, curve.frame.x, -curve.frame.y), curve.radius)
        is Ellipse -> Ellipse(Frame(curve.frame.origin, curve.frame.x, -curve.frame.y), curve.major, curve.minor)
        else -> fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "an offset edge along a ${curve::class.simpleName} found running backwards is not built yet",
            listOf(curve.point(0.0)),
        )
    }

    private companion object {
        /** How far apart two unit normals may be for their faces to meet smoothly. */
        const val SMOOTH = SMOOTH_NORMALS
        const val MEETING_STEPS = 12

        /** How near parallel, as a sine, two surfaces' normals are where a move has brought them to touch. */
        const val NEAR_TOUCHING = 1e-2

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
