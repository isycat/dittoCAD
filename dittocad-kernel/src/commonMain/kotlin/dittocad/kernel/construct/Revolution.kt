package dittocad.kernel.construct

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** The roles of a revolution's end faces; its sides are named as an extrusion's are. */
object RevolutionRoles {
    /** The profile where a turn short of whole starts, and where it ends. */
    const val START = "start"
    const val END = "end"
}

/**
 * A profile drawn in [frame]'s xy plane, where x is not negative, turned [angle] right-handed about the frame's y axis,
 * a whole turn at 2π. Each piece of the profile sweeps a surface of revolution in closed form: a line along the axis
 * sweeps nothing, one square to it a plane, one parallel to it a cylinder, any other a cone with its apex on the axis;
 * an arc centred on the axis sweeps a sphere, any other a torus. A turn short of whole is closed by the profile at
 * either end. An arc centred on the axis is split 45° either side of its centre, so the caps round the axis keep the
 * sphere's own poles off them, square to the axis.
 */
internal class Revolution(
    private val frame: Frame,
    private val angle: Double,
    private val prefix: String,
    private val tolerance: Tolerance,
) {
    private val whole = angle >= TWO_PI - tolerance.angular
    private val axis = frame.y

    /** Where the profile's x axis points after turning [phi]: the frame's x, turning towards its −z. */
    private fun radial(phi: Double): Vec3 = frame.x * cos(phi) - frame.z * sin(phi)

    private fun place(p: Vec2, phi: Double): Vec3 = frame.origin + axis * p.y + radial(phi) * p.x

    /** The frame about the axis at height [y] whose angle is the turn's: its x the profile's, its z the axis. */
    private fun around(y: Double): Frame = Frame(frame.origin + axis * y, frame.x, -frame.z)

    /** One piece of a profile loop, a line or an arc from [from] to [to], and the side of it its loop's material lies. */
    private class Piece(
        val from: Vec2,
        val to: Vec2,
        val centre: Vec2?,
        val counterclockwise: Boolean,
        val name: String,
        val materialLeft: Boolean,
    )

    fun build(profile: Profile): Body {
        val loops = profile.loops.mapIndexed { index, loop -> piecesOf(loop, index) }
        loops.flatten().forEach(::requireBeside)
        val sides = loops.flatten().mapNotNull(::sideOf)
        val caps = if (whole) emptyList() else listOf(cap(loops, 0.0, RevolutionRoles.START), cap(loops, angle, RevolutionRoles.END))
        return Body(sides + caps)
    }

    /** The loop's pieces: a circle as two arcs, and an arc centred on the axis split 45° either side of its centre. */
    private fun piecesOf(loop: ProfileLoop, index: Int): List<Piece> {
        // The material lies left of travel round a counterclockwise outer loop, and outside a hole.
        val materialLeft = loop.isCounterclockwise == (index == 0)
        val path = when (loop) {
            is ProfileLoop.Path -> loop
            is ProfileLoop.Round -> {
                val near = Vec2(loop.centre.x - loop.radius, loop.centre.y)
                val far = Vec2(loop.centre.x + loop.radius, loop.centre.y)
                ProfileLoop.Path(
                    far,
                    listOf(Segment.ArcTo(near, loop.centre, loop.counterclockwise), Segment.ArcTo(far, loop.centre, loop.counterclockwise)),
                )
            }
        }
        return path.pieces.flatMapIndexed { at, (from, segment) ->
            val name = ExtrusionRoles.side(index, at)
            when (segment) {
                is Segment.LineTo -> listOf(Piece(from, segment.end, null, true, name, materialLeft))
                is Segment.ArcTo -> split(from, segment).let { points ->
                    points.zipWithNext().mapIndexed { k, (a, b) ->
                        Piece(a, b, segment.centre, segment.counterclockwise, if (points.size > 2) "$name~${k + 1}" else name, materialLeft)
                    }
                }
            }
        }
    }

    /** The arc's turn from its start, signed: positive counterclockwise. */
    private fun sweepOf(from: Vec2, to: Vec2, centre: Vec2, counterclockwise: Boolean): Double {
        val begin = atan2(from.y - centre.y, from.x - centre.x)
        return wrapped(atan2(to.y - centre.y, to.x - centre.x) - begin, if (counterclockwise) 0.0 else -TWO_PI, TWO_PI)
    }

    /** An arc's points: its ends, and for an arc centred on the axis, where it passes 45° above or below its centre. */
    private fun split(from: Vec2, arc: Segment.ArcTo): List<Vec2> {
        if (!onAxis(arc.centre)) return listOf(from, arc.end)
        val radius = from.distanceTo(arc.centre)
        val start = atan2(from.y - arc.centre.y, from.x - arc.centre.x)
        val sweep = sweepOf(from, arc.end, arc.centre, arc.counterclockwise)
        val marks = listOf(PI / 4, -PI / 4).map { start + wrapped(it - start, if (sweep > 0.0) 0.0 else -TWO_PI, TWO_PI) }
            .filter { (it - start) / sweep in SPLIT_MARGIN..(1.0 - SPLIT_MARGIN) }
            .sortedBy { (it - start) / sweep }
        return listOf(from) + marks.map { arc.centre + Vec2(cos(it), sin(it)) * radius } + arc.end
    }

    private fun onAxis(p: Vec2) = abs(p.x) <= tolerance.linear

    /** The profile keeps to the side of the axis where x is not negative, and an arc off the axis does not reach it. */
    private fun requireBeside(piece: Piece) {
        if (piece.from.x < -tolerance.linear || piece.to.x < -tolerance.linear) {
            fail(
                FailureKind.INVALID_INPUT,
                "a revolution's profile reaches across the axis it turns about",
                listOf(place(piece.from, 0.0)),
                remedy = "keep the profile on one side of the axis",
            )
        }
        val centre = piece.centre ?: return
        if (!onAxis(centre) && centre.x - centre.distanceTo(piece.from) < tolerance.linear) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "turning an arc whose circle reaches the axis is not built yet: it sweeps a torus that passes through itself",
                listOf(place(piece.from, 0.0)),
            )
        }
    }

    /** The surface [piece] sweeps; null for a line along the axis, which sweeps nothing. */
    private fun surfaceOf(piece: Piece): Surface? {
        val (from, to) = piece.from to piece.to
        val centre = piece.centre
        return when {
            centre == null && onAxis(from) && onAxis(to) -> null
            centre == null && abs(from.y - to.y) <= tolerance.linear -> Plane(around(from.y))
            centre == null && abs(from.x - to.x) <= tolerance.linear -> Cylinder(around(0.0), from.x)
            centre == null -> {
                val slope = (to.x - from.x) / (to.y - from.y)
                Cone(around(from.y - from.x / slope), 0.0, slope)
            }
            onAxis(centre) -> {
                val radius = centre.distanceTo(from)
                val pole = listOf(from, to).firstOrNull(::onAxis)?.let { if (it.y > centre.y) axis else -axis }
                // A cap round the axis has the sphere's own poles square to the axis, and the axis half a turn from its seam.
                Sphere(if (pole == null) around(centre.y) else Frame(frame.origin + axis * centre.y, -pole, frame.x), radius)
            }
            else -> {
                val start = atan2(from.y - centre.y, from.x - centre.x)
                val sweep = sweepOf(from, to, centre, piece.counterclockwise)
                Torus(around(centre.y), centre.x, centre.distanceTo(from), start + sweep / 2 - PI)
            }
        }
    }

    /** What a point of the profile turns into: a circle, or an arc and its two ends, or a pole on the axis. */
    private class Turned(val first: Vertex, val last: Vertex, val arc: Edge?)

    private val turned = HashMap<Vec2, Turned>()

    private fun turnedAt(p: Vec2): Turned = turned.getOrPut(p) {
        if (onAxis(p)) {
            Vertex(place(p, 0.0)).let { Turned(it, it, null) }
        } else {
            val circle = Circle(Frame(frame.origin + axis * p.y, frame.x, -frame.z), p.x)
            val first = Vertex(circle.point(0.0))
            val last = if (whole) first else Vertex(circle.point(angle))
            Turned(first, last, Edge(circle, 0.0, if (whole) TWO_PI else angle, first, last))
        }
    }

    /** Each piece's edge where the turn starts and where it ends, shared by its side and the end face; one for a piece on the axis. */
    private val profileEdges = HashMap<Pair<Piece, Boolean>, Edge>()

    private fun profileEdge(piece: Piece, atEnd: Boolean): Edge =
        profileEdges.getOrPut(piece to (atEnd && !(onAxis(piece.from) && onAxis(piece.to)))) {
            val phi = if (atEnd) angle else 0.0
            val pick = { p: Vec2 -> turnedAt(p).let { if (atEnd) it.last else it.first } }
            val (start, end) = pick(piece.from) to pick(piece.to)
            val centre = piece.centre
            if (centre == null) {
                val length = start.position.distanceTo(end.position)
                Edge(Line(start.position, (end.position - start.position) / length), 0.0, length, start, end)
            } else {
                val circle = Circle(Frame(place(centre, phi), radial(phi), axis), centre.distanceTo(piece.from))
                val begin = atan2(piece.from.y - centre.y, piece.from.x - centre.x)
                val sweep = sweepOf(piece.from, piece.to, centre, piece.counterclockwise)
                if (sweep > 0.0) Edge(circle, begin, begin + sweep, start, end) else Edge(circle, begin + sweep, begin, end, start)
            }
        }

    /** The face [piece] sweeps, its outward normal pointing away from the profile's material. */
    private fun sideOf(piece: Piece): Face? {
        val surface = surfaceOf(piece) ?: return null
        val phi = if (whole) 0.0 else angle / 2
        val middle = midpoint(piece)
        val outward = outwardAt(piece, middle).let { radial(phi) * it.x + axis * it.y }
        val forward = (surface.normal(surface.parameters(place(middle, phi))) dot outward) > 0.0
        val name = FaceName("$prefix.${piece.name}")
        val circles = listOf(piece.from, piece.to).mapNotNull { turnedAt(it).arc }
        if (whole) return Face(surface, forward, wholeLoops(piece, circles, surface, forward), name)
        val edges = circles + listOf(profileEdge(piece, false), profileEdge(piece, true))
        return Face(surface, forward, listOf(closedLoop(edges, surface, forward)), name)
    }

    /**
     * Round a whole turn each circle a piece's ends sweep is a loop of its own, run so the face lies on its left about the
     * face's outward normal: towards the rest of the piece from that end.
     */
    private fun wholeLoops(piece: Piece, circles: List<Edge>, surface: Surface, forward: Boolean): List<Loop> = circles.map { circle ->
        val atFrom = circle === turnedAt(piece.from).arc
        val end = if (atFrom) piece.from else piece.to
        // Into the piece from that end: along it from its start, back along it from its end.
        val inward = tangentAt(piece, end).let { if (atFrom) it else it * -1.0 }.let { radial(0.0) * it.x + axis * it.y }
        val at = place(end, 0.0)
        val normal = surface.normal(surface.parameters(at)) * (if (forward) 1.0 else -1.0)
        Loop(listOf(Coedge(circle, ((normal cross circle.curve.derivative(0.0)) dot inward) > 0.0)))
    }

    /** The profile's outward normal at [p] on [piece], in its plane: to the side away from its loop's material. */
    private fun outwardAt(piece: Piece, p: Vec2): Vec2 {
        val travel = tangentAt(piece, p)
        val right = Vec2(travel.y, -travel.x)
        return if (piece.materialLeft) right else right * -1.0
    }

    private fun tangentAt(piece: Piece, p: Vec2): Vec2 {
        val centre = piece.centre ?: return (piece.to - piece.from).let { it * (1.0 / it.length) }
        val out = (p - centre).let { it * (1.0 / it.length) }
        return if (piece.counterclockwise) Vec2(-out.y, out.x) else Vec2(out.y, -out.x)
    }

    private fun midpoint(piece: Piece): Vec2 {
        val centre = piece.centre ?: return (piece.from + piece.to) * HALF
        val begin = atan2(piece.from.y - centre.y, piece.from.x - centre.x)
        val turn = begin + sweepOf(piece.from, piece.to, centre, piece.counterclockwise) / 2
        return centre + Vec2(cos(turn), sin(turn)) * centre.distanceTo(piece.from)
    }

    /**
     * The profile where the turn starts or ends. Its plane's normal, the turn's direction backwards, points out of the
     * solid at the start and into it at the end.
     */
    private fun cap(loops: List<List<Piece>>, phi: Double, role: String): Face {
        val plane = Plane(Frame(frame.origin, radial(phi), axis))
        val forward = phi == 0.0
        val atEnd = phi != 0.0
        val faceLoops = loops.mapIndexed { index, pieces ->
            closedLoop(pieces.map { profileEdge(it, atEnd) }, plane, if (index == 0) forward else !forward)
        }
        return Face(plane, forward, faceLoops, FaceName("$prefix.$role"))
    }

    private companion object {
        const val HALF = 0.5
        const val SPLIT_MARGIN = 1e-9
    }
}
