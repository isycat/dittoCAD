package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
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
import dittocad.numbers.Notation
import kotlin.math.atan2

/** The roles of the faces an extrusion makes; a face is named `<prefix>.<role>`. */
object ExtrusionRoles {
    const val BOTTOM = "bottom"
    const val TOP = "top"

    /** The side swept by piece [piece] of loop [loop]; the outer loop is loop 0. */
    fun side(loop: Int, piece: Int) = if (loop == 0) "side$piece" else "hole$loop.side$piece"
}

/** Constructors for solids from exact profiles. */
object Solids {
    /** A box with its first corner at the frame's origin, extending along the frame's positive axes. */
    fun box(size: Vec3, name: String, frame: Frame = Frame.WORLD, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        extrude(Profile.rectangle(size.x, size.y), frame, size.z, name, tolerance)

    /** A cylinder standing on the frame's xy plane, around its z axis. */
    fun cylinder(
        radius: Double,
        height: Double,
        name: String,
        frame: Frame = Frame.WORLD,
        tolerance: Tolerance = Tolerance.DEFAULT,
    ): Outcome<Body> = extrude(Profile.circle(radius), frame, height, name, tolerance)

    /** [profile], drawn in [frame]'s xy plane, swept [distance] along the frame's z axis. */
    fun extrude(profile: Profile, frame: Frame, distance: Double, name: String, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf {
            if (!distance.isFinite() || profile.loops.any { !it.isFinite }) {
                fail(
                    FailureKind.INVALID_INPUT,
                    "an extrusion's distance or profile is not a finite number",
                    at = listOf(frame.origin),
                    remedy = "check its sizes: a square root of a negative size, or one too large to hold, has no value",
                )
            }
            if (distance <= tolerance.linear) {
                fail(
                    FailureKind.INVALID_INPUT,
                    "an extrusion of ${Notation.DEFAULT.length(distance)} has no thickness",
                    remedy = "use a distance larger than ${Notation.DEFAULT.length(tolerance.linear)}",
                )
            }
            Extrusion(frame, distance, name, tolerance).build(profile)
        }
}

private class Extrusion(val frame: Frame, val distance: Double, val prefix: String, val tolerance: Tolerance) {
    private val up = frame.z * distance

    /** One profile loop swept: its loops on the bottom and top faces, and the faces it sweeps. */
    private class Swept(val bottom: Loop, val top: Loop, val sides: List<Face>)

    /** One piece of a profile loop swept: its edge uses on the bottom and top faces, and the face it sweeps. */
    private class SweptPiece(val bottom: Coedge, val top: Coedge, val side: Face)

    fun build(profile: Profile): Body {
        val swept = profile.loops.mapIndexed { index, loop -> sweep(loop, index) }
        val bottom = Face(Plane(frame), forward = false, swept.map { it.bottom.reversed() }, faceName(ExtrusionRoles.BOTTOM))
        val topFrame = Frame(frame.origin + up, frame.x, frame.y)
        val top = Face(Plane(topFrame), forward = true, swept.map { it.top }, faceName(ExtrusionRoles.TOP))
        return Body(listOf(bottom, top) + swept.flatMap { it.sides })
    }

    private fun faceName(role: String) = FaceName("$prefix.$role")

    private fun point(p: Vec2): Vec3 = frame.origin + frame.x * p.x + frame.y * p.y

    private fun sweep(loop: ProfileLoop, index: Int): Swept = when (loop) {
        is ProfileLoop.Round -> sweepRound(loop, index)
        is ProfileLoop.Path -> sweepPath(loop, index)
    }

    private fun sweepRound(loop: ProfileLoop.Round, index: Int): Swept {
        if (loop.radius <= tolerance.linear) {
            fail(FailureKind.INVALID_INPUT, "a circle of radius ${Notation.DEFAULT.length(loop.radius)} is a point")
        }
        val centre = point(loop.centre)
        val (bottomEdge, topEdge) = listOf(centre, centre + up).map { at ->
            val circle = Circle(Frame(at, frame.x, frame.y), loop.radius)
            val vertex = Vertex(circle.point(0.0))
            Edge(circle, 0.0, TWO_PI, vertex, vertex)
        }
        val along = loop.counterclockwise
        val wall = Cylinder(Frame(centre, frame.x, frame.y), loop.radius)
        val rings = listOf(Loop(listOf(Coedge(bottomEdge, along))), Loop(listOf(Coedge(topEdge, !along))))
        return Swept(
            Loop(listOf(Coedge(bottomEdge, along))),
            Loop(listOf(Coedge(topEdge, along))),
            listOf(Face(wall, forward = along, rings, faceName(ExtrusionRoles.side(index, 0)))),
        )
    }

    private fun sweepPath(loop: ProfileLoop.Path, index: Int): Swept {
        if (loop.hasDegeneratePiece(tolerance.linear)) {
            fail(FailureKind.INVALID_INPUT, "loop $index of the profile has a piece of zero length or an arc off its circle")
        }
        val corners = loop.pieces.map { (from, _) -> from }
        val bottomVertices = corners.map { Vertex(point(it)) }
        val topVertices = corners.map { Vertex(point(it) + up) }
        val risers = corners.indices.map {
            Edge(Line(bottomVertices[it].position, frame.z), 0.0, distance, bottomVertices[it], topVertices[it])
        }
        val pieces = loop.pieces.mapIndexed { piece, (from, segment) ->
            val next = (piece + 1) % corners.size
            val bottom = pieceEdge(segment, from, bottomVertices[piece], bottomVertices[next], Vec3.ZERO)
            val top = pieceEdge(segment, from, topVertices[piece], topVertices[next], up)
            val sideLoop = Loop(listOf(bottom, Coedge(risers[next], true), top.reversed(), Coedge(risers[piece], false)))
            SweptPiece(bottom, top, sideFace(segment, from, sideLoop, faceName(ExtrusionRoles.side(index, piece))))
        }
        return Swept(Loop(pieces.map { it.bottom }), Loop(pieces.map { it.top }), pieces.map { it.side })
    }

    private fun pieceEdge(segment: Segment, from: Vec2, start: Vertex, end: Vertex, lift: Vec3): Coedge = when (segment) {
        is Segment.LineTo -> {
            val direction = (end.position - start.position).normalized()
            Coedge(Edge(Line(start.position, direction), 0.0, start.position.distanceTo(end.position), start, end), true)
        }

        is Segment.ArcTo -> {
            val circle = Circle(Frame(point(segment.centre) + lift, frame.x, frame.y), from.distanceTo(segment.centre))
            val begin = atan2(from.y - segment.centre.y, from.x - segment.centre.x)
            val sweep = segment.sweep(from)
            if (sweep > 0.0) {
                Coedge(Edge(circle, begin, begin + sweep, start, end), true)
            } else {
                Coedge(Edge(circle, begin + sweep, begin, end, start), false)
            }
        }
    }

    private fun sideFace(segment: Segment, from: Vec2, loop: Loop, name: FaceName): Face = when (segment) {
        is Segment.LineTo -> {
            val along = (point(segment.end) - point(from)).normalized()
            Face(Plane(Frame(point(from), along, frame.z)), forward = true, listOf(loop), name)
        }

        is Segment.ArcTo -> {
            val axisFrame = Frame(point(segment.centre), frame.x, frame.y)
            Face(Cylinder(axisFrame, from.distanceTo(segment.centre)), segment.counterclockwise, listOf(loop), name)
        }
    }
}
