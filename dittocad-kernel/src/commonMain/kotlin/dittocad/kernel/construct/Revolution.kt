package dittocad.kernel.construct

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.boolean.withSplitEdgesJoined
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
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
import dittocad.kernel.topology.chained
import dittocad.kernel.topology.poledClear
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** The roles of a revolution's end faces; its sides are named as an extrusion's are. */
object RevolutionRoles {
    /** The profile where a turn short of whole starts, and where it ends. */
    const val START = "start"
    const val END = "end"
}

/**
 * The surfaces a profile's pieces sweep turning about an axis, each in closed form, the pieces drawn where x is their
 * distance from the axis and y their height along it: a line along the axis sweeps nothing, one square to it a plane,
 * one parallel to it a cylinder, any other a cone with its apex on the axis; an arc centred on the axis sweeps a sphere,
 * any other a torus. [around] is the frame about the axis at a height: its z the axis, its x where the turn starts.
 */
internal class Turning(private val around: (Double) -> Frame, private val tolerance: Tolerance) {
    fun onAxis(p: Vec2) = abs(p.x) <= tolerance.linear

    /** Whether [piece] is a line along the axis, which sweeps nothing. */
    fun alongAxis(piece: ProfilePiece) = piece.centre == null && piece.curve == null && onAxis(piece.from) && onAxis(piece.to)

    /**
     * Where [piece] is split before it turns: an arc centred off the axis where its circle touches the axis, where its
     * torus closes to a point. An arc centred on the axis turns into one face of its sphere, which may hold the sphere's
     * poles, and a line is not split.
     */
    fun splits(piece: ProfilePiece): List<Vec2> {
        val centre = piece.centre ?: return emptyList()
        return if (!onAxis(centre) &&
            abs(centre.x - centre.distanceTo(piece.from)) <= tolerance.linear
        ) {
            listOf(Vec2(0.0, centre.y))
        } else {
            emptyList()
        }
    }

    /**
     * The surface [curve] sweeps a whole turn about the axis, exactly: a rational B-spline, round the axis in u as a circle
     * of four quarters is, along the curve in v; closed in u, its seam where the turn starts.
     */
    private fun revolved(curve: BSplineCurve): Surface {
        val level = around(0.0)
        val net = (0..QUARTERS * 2).map { k ->
            val angle = k * PI / 4
            val reach = if (k % 2 == 0) 1.0 else sqrt(2.0)
            val out = (level.x * cos(angle) + level.y * sin(angle)) * reach
            curve.points.map { level.origin + level.z * it.y + out * it.x }
        }
        val weights = (0..QUARTERS * 2).map { k ->
            val round = if (k % 2 == 0) 1.0 else sqrt(2.0) / 2
            curve.points.indices.map { round * (curve.weights?.get(it) ?: 1.0) }
        }
        val knotsU =
            listOf(0.0, 0.0, 0.0) + (1 until QUARTERS).flatMap { listOf(it * PI / 2, it * PI / 2) } + listOf(TWO_PI, TWO_PI, TWO_PI)
        return BSplineSurface(2, curve.degree, knotsU, curve.knots, net, weights)
    }

    private companion object {
        /** A whole turn as a rational spline is drawn in quarters. */
        const val QUARTERS = 4
    }

    /** The surface [piece] sweeps; null for a line along the axis, which sweeps nothing. */
    fun surfaceOf(piece: ProfilePiece): Surface? {
        val (from, to) = piece.from to piece.to
        val centre = piece.centre
        piece.curve?.let { curve ->
            if (piece.leastX <= tolerance.linear) {
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "turning a curve that reaches the axis is not built yet: it closes to a point there",
                    remedy = "start the curve a little way off the axis, or join it to the axis by a line",
                )
            }
            return revolved(curve)
        }
        return when {
            alongAxis(piece) -> null
            centre == null && abs(from.y - to.y) <= tolerance.linear -> Plane(around(from.y))
            centre == null && abs(from.x - to.x) <= tolerance.linear -> Cylinder(around(0.0), from.x)
            centre == null -> {
                val slope = (to.x - from.x) / (to.y - from.y)
                Cone(around(from.y - from.x / slope), 0.0, slope)
            }
            onAxis(centre) -> {
                Sphere(around(centre.y), centre.distanceTo(from))
            }
            else -> {
                val start = atan2(from.y - centre.y, from.x - centre.x)
                Torus(around(centre.y), centre.x, centre.distanceTo(from), start + piece.sweep / 2 - PI)
            }
        }
    }
}

/**
 * A profile drawn in [frame]'s xy plane, where x is not negative, turned [angle] right-handed about the frame's y axis,
 * a whole turn at 2π. Each piece of the profile sweeps a surface of revolution in closed form ([Turning]). A turn short
 * of whole is closed by the profile at either end.
 */
internal class Revolution(
    private val frame: Frame,
    private val angle: Double,
    private val prefix: String,
    private val tolerance: Tolerance,
) {
    private val whole = angle >= TWO_PI - tolerance.angular

    private companion object {
        /** Where above and below its centre an arc centred on the axis was parted, as an angle: 45°. */
        const val FORMER_SPLIT = PI / 4
    }
    private val axis = frame.y

    /** The frame about the axis at a height whose angle is the turn's: its x the profile's, its z the axis. */
    private val turningAt = { y: Double -> Frame(frame.origin + axis * y, frame.x, -frame.z) }
    private val turning = Turning(turningAt, tolerance)

    /** Where the profile's x axis points after turning [phi]: the frame's x, turning towards its −z. */
    private fun radial(phi: Double): Vec3 = frame.x * cos(phi) - frame.z * sin(phi)

    private fun place(p: Vec2, phi: Double): Vec3 = frame.origin + axis * p.y + radial(phi) * p.x

    fun build(profile: Profile): Body {
        val rings = profile.loops.withIndex().filter { (_, loop) ->
            whole && loop is ProfileLoop.Round &&
                loop.centre.x - loop.radius > tolerance.linear
        }
        val ringIndices = rings.mapTo(LinkedHashSet()) { it.index }
        val nonRings = profile.loops.withIndex().filterNot { it.index in ringIndices }
        val loops = nonRings.map { (index, loop) -> piecesOf(loop, index) }
        loops.flatten().forEach(::requireBeside)
        val caps = if (whole) emptyList() else listOf(cap(loops, 0.0, RevolutionRoles.START), cap(loops, angle, RevolutionRoles.END))
        val capUses = caps.flatMap { cap -> cap.loops.flatMap(Loop::coedges) }.associate { it.edge to it.forward }
        val circles = nonRings.map { (_, loop) ->
            loop is ProfileLoop.Round &&
                loop.centre.x - loop.radius > tolerance.linear
        }
        val sides = loops.zip(circles).flatMap { (pieces, circle) ->
            pieces.mapNotNull { sideOf(it, capUses) }.let { faces -> if (circle) listOf(joined(faces)) else faces }
        } + rings.map { (index, loop) -> ringOf(loop as ProfileLoop.Round, index) }
        // A circle's arcs where it bounds one face round the tube, between it and an end, are the circle.
        return Body(sides + caps).let { if (circles.any { it } && !whole) it.withSplitEdgesJoined(tolerance) else it }
    }

    /**
     * The face a whole circle clear of the axis sweeps a whole turn: all of a torus, with no edge ([isWhole]). Its outward
     * normal points out of the tube round an outline, into it round a hole.
     */
    private fun ringOf(circle: ProfileLoop.Round, index: Int): Face {
        val torus = Torus(turningAt(circle.centre.y), circle.centre.x, circle.radius)
        // Files know it by the names of the two halves of the circle too, as it was made in two faces.
        val names = (0 until 2).map { FaceName("$prefix.${ExtrusionRoles.side(index, it)}") }
        return Face(torus, index == 0, emptyList(), names.first(), names.toSet())
    }

    /**
     * The faces a circle clear of the axis sweeps part of a turn, one for each of its arcs, as one: the face round the
     * torus's tube ([Face.tiled]) that the circle at each end of the turn bounds. It answers to each arc's name.
     */
    private fun joined(faces: List<Face>): Face {
        val uses = faces.flatMap { face -> face.loops.flatMap(Loop::coedges) }
        val count = uses.groupingBy { it.edge }.eachCount()
        val first = faces.first()
        return Face(
            first.surface,
            first.forward,
            chained(
                uses.filter {
                    count.getValue(it.edge) == 1
                },
            ),
            first.name,
            faces.flatMapTo(LinkedHashSet()) { it.origins },
        )
    }

    /** The loop's pieces: a circle as two arcs, and an arc where its circle touches the axis. */
    private fun piecesOf(loop: ProfileLoop, index: Int): List<ProfilePiece> {
        // The material lies left of travel round a counterclockwise outer loop, and outside a hole.
        val materialLeft = loop.isCounterclockwise == (index == 0)
        return loop.asPath().pieces.flatMapIndexed { at, (from, segment) ->
            val name = ExtrusionRoles.side(index, at)
            val arc = segment as? Segment.ArcTo
            val curve = (segment as? Segment.CurveTo)?.curve
            val whole = ProfilePiece(from, segment.end, arc?.centre, arc?.counterclockwise ?: true, name, materialLeft, curve)
            whole.split(turning.splits(whole))
        }
    }

    /**
     * The profile keeps to the side of the axis where x is not negative, and an arc centred off the axis does not reach
     * it. Its circle may: the arc then turns into the outside of a torus wider than its ring, which passes through
     * itself only where the arc is not, as a fillet round a rim of more than half the rim's radius does.
     */
    private fun requireBeside(piece: ProfilePiece) {
        if (piece.from.x < -tolerance.linear || piece.to.x < -tolerance.linear || piece.leastX < -tolerance.linear) {
            fail(
                FailureKind.INVALID_INPUT,
                "a revolution's profile reaches across the axis it turns about",
                listOf(place(piece.from, 0.0)),
                remedy = "keep the profile on one side of the axis",
            )
        }
        val centre = piece.centre ?: return
        if (!turning.onAxis(centre) && piece.leastX < tolerance.linear) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "turning an arc that reaches the axis off its centre is not built yet: it closes to a point there",
                listOf(place(piece.from, 0.0)),
            )
        }
    }

    /** What a point of the profile turns into: a circle, or an arc and its two ends, or a pole on the axis. */
    private class Turned(val first: Vertex, val last: Vertex, val arc: Edge?)

    private val turned = LinkedHashMap<Vec2, Turned>()

    private fun turnedAt(p: Vec2): Turned = turned.getOrPut(p) {
        if (turning.onAxis(p)) {
            Vertex(place(p, 0.0)).let { Turned(it, it, null) }
        } else {
            val circle = Circle(Frame(frame.origin + axis * p.y, frame.x, -frame.z), p.x)
            val first = Vertex(circle.point(0.0))
            val last = if (whole) first else Vertex(circle.point(angle))
            Turned(first, last, Edge(circle, 0.0, if (whole) TWO_PI else angle, first, last))
        }
    }

    /** Each piece's edge where the turn starts and where it ends, shared by its side and the end face; one for a piece on the axis. */
    private val profileEdges = LinkedHashMap<Pair<ProfilePiece, Boolean>, Edge>()

    private fun profileEdge(piece: ProfilePiece, atEnd: Boolean): Edge =
        profileEdges.getOrPut(piece to (atEnd && !turning.alongAxis(piece))) {
            val phi = if (atEnd) angle else 0.0
            val pick = { p: Vec2 -> turnedAt(p).let { if (atEnd) it.last else it.first } }
            piece.edgeIn(Frame(frame.origin, radial(phi), axis), pick(piece.from), pick(piece.to))
        }

    /** The face [piece] sweeps, its outward normal pointing away from the profile's material. */
    private fun sideOf(piece: ProfilePiece, capUses: Map<Edge, Boolean>): Face? {
        val turned = turning.surfaceOf(piece) ?: return null
        val phi = if (whole) 0.0 else angle / 2
        val middle = piece.midpoint
        val outward = piece.outwardAt(middle).let { radial(phi) * it.x + axis * it.y }
        val forward = (turned.normal(turned.parameters(place(middle, phi))) dot outward) > 0.0
        val name = FaceName("$prefix.${piece.name}")
        val circles = listOf(piece.from, piece.to).mapNotNull { turnedAt(it).arc }
        // Each end of the turn bounds the side the other way to the profile there: so the side's loop runs round it,
        // where the side holds a pole of its sphere and its loop's run alone does not say which side it bounds.
        val loops = if (whole) {
            wholeLoops(piece, circles, turned, forward)
        } else {
            val edges = circles + listOf(profileEdge(piece, false), profileEdge(piece, true))
            listOf(
                closedLoop(edges, turned, forward).let { loop ->
                    if (loop.coedges.any { capUses[it.edge] == it.forward }) loop.reversed() else loop
                },
            )
        }
        // A ball's face holds a pole of its sphere where it reaches the axis, and keeps its edges off the poles.
        val surface = (turned as? Sphere)?.let { poledClear(it, loops) } ?: turned
        return Face(surface, forward, loops, name, formerNames(piece))
    }

    /**
     * The names files know a face of a sphere by besides its own: those of the pieces of its arc 45° above and below the
     * arc's centre, `side0~1` to `side0~3`, where the arc reaches past them, as the face was made in such pieces.
     */
    private fun formerNames(piece: ProfilePiece): Set<FaceName> {
        val centre = piece.centre?.takeIf(turning::onAxis) ?: return emptySet()
        val radius = centre.distanceTo(piece.from)
        val pieces = piece.split(listOf(FORMER_SPLIT, -FORMER_SPLIT).map { centre + Vec2(cos(it), sin(it)) * radius })
        return if (pieces.size > 1) pieces.mapTo(LinkedHashSet()) { FaceName("$prefix.${it.name}") } else emptySet()
    }

    /**
     * Round a whole turn each circle a piece's ends sweep is a loop of its own, run so the face lies on its left about the
     * face's outward normal: towards the rest of the piece from that end.
     */
    private fun wholeLoops(piece: ProfilePiece, circles: List<Edge>, surface: Surface, forward: Boolean): List<Loop> =
        circles.map { circle ->
            val atFrom = circle === turnedAt(piece.from).arc
            val end = if (atFrom) piece.from else piece.to
            // Into the piece from that end: along it from its start, back along it from its end.
            val inward = piece.tangentAt(end).let { if (atFrom) it else it * -1.0 }.let { radial(0.0) * it.x + axis * it.y }
            val at = place(end, 0.0)
            val normal = surface.normal(surface.parameters(at)) * (if (forward) 1.0 else -1.0)
            Loop(listOf(Coedge(circle, ((normal cross circle.curve.derivative(0.0)) dot inward) > 0.0)))
        }

    /**
     * The profile where the turn starts or ends. Its plane's normal, the turn's direction backwards, points out of the
     * solid at the start and into it at the end.
     */
    private fun cap(loops: List<List<ProfilePiece>>, phi: Double, role: String): Face {
        val plane = Plane(Frame(frame.origin, radial(phi), axis))
        val forward = phi == 0.0
        val atEnd = phi != 0.0
        val faceLoops = loops.mapIndexed { index, pieces ->
            closedLoop(pieces.map { profileEdge(it, atEnd) }, plane, if (index == 0) forward else !forward)
        }
        return Face(plane, forward, faceLoops, FaceName("$prefix.$role"))
    }
}
