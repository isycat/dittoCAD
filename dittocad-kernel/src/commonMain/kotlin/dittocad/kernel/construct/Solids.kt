package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.numbers.Message
import kotlin.math.abs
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
                    Message.say("an extrusion of {} has no thickness", Message.Size.Length(distance)),
                    fix = Message.say("use a distance larger than {}", Message.Size.Length(tolerance.linear)),
                )
            }
            Extrusion(frame, distance, name, tolerance).build(profile)
        }

    /**
     * [profile], drawn in [frame]'s xy plane on one side of [axis], a line in that plane, turned [angle] radians about the
     * axis, right-handed about its direction: a whole turn at 2π closes the solid, and any less is closed by the profile
     * where the turn starts and where it ends ([RevolutionRoles]). A piece on the axis sweeps nothing; a profile across it
     * is refused.
     */
    fun revolve(
        profile: Profile,
        frame: Frame,
        axis: Axis2,
        angle: Double,
        name: String,
        tolerance: Tolerance = Tolerance.DEFAULT,
    ): Outcome<Body> = outcomeOf {
        val finite = angle.isFinite() && axis.point.isFinite && axis.direction.isFinite && profile.loops.all { it.isFinite }
        if (!finite || axis.direction.length <= tolerance.linear) {
            fail(
                FailureKind.INVALID_INPUT,
                "a revolution's angle, axis or profile is not a finite number",
                at = listOf(frame.origin),
                remedy = "check its sizes and its axis",
            )
        }
        if (angle <= tolerance.angular || angle > TWO_PI + tolerance.angular) {
            fail(FailureKind.INVALID_INPUT, "a revolution turns more than nothing and at most a whole turn", at = listOf(frame.origin))
        }
        val along = axis.direction * (1.0 / axis.direction.length)
        val left = Vec2(-along.y, along.x)
        val reach = profile.loops.flatMap { it.points() }.map { (it - axis.point) dot left }
        // The profile's side of the axis becomes the turn's x; across the axis is refused as the turn is built.
        val toward = if ((reach.maxOrNull() ?: 0.0) > tolerance.linear) left else left * -1.0
        val mirrored = (toward cross along) < 0.0
        val local = { p: Vec2 -> (p - axis.point).let { Vec2(it dot toward, it dot along) } }
        val turned = Frame(
            frame.origin + frame.x * axis.point.x + frame.y * axis.point.y,
            frame.x * toward.x + frame.y * toward.y,
            frame.x * along.x + frame.y * along.y,
        )
        Revolution(turned, angle.coerceAtMost(TWO_PI), name, tolerance).build(profile.mapped(local, mirrored))
    }

    /**
     * A solid lofted through [sections] in order: planar [Profile]s placed on frames and an optional apex [LoftSection.Point]
     * at either end. Consecutive coaxial circles produce exact cylinders or cones, coplanar straight segments exact planes,
     * and general shapes clamped tensor-product B-spline surfaces (ruled when [ruled], smooth otherwise, with optional
     * end tangencies [startEnd] and [finishEnd]).
     */
    fun loft(
        sections: List<LoftSection>,
        name: String,
        ruled: Boolean = false,
        startEnd: LoftEnd = LoftEnd.Free,
        finishEnd: LoftEnd = LoftEnd.Free,
        tolerance: Tolerance = Tolerance.DEFAULT,
    ): Outcome<Body> = Lofts.loft(sections, name, ruled, startEnd, finishEnd, tolerance)

    /**
     * [profile], drawn in [frame]'s xy plane, carried along [path] and kept square to it: along a line it moves straight,
     * round an arc it turns about the arc's axis. The path starts on the profile's plane, square to it, to either side,
     * and each piece leaves as the last arrived. An open path is closed by the profile at either end ([SweepRoles]); one
     * that ends where it starts has no ends.
     */
    fun sweep(profile: Profile, frame: Frame, path: SweepPath, name: String, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf {
            if (!path.isFinite || profile.loops.any { !it.isFinite }) {
                fail(
                    FailureKind.INVALID_INPUT,
                    "a sweep's path or profile is not a finite number",
                    at = listOf(frame.origin),
                    remedy = "check its sizes: a square root of a negative size, or one too large to hold, has no value",
                )
            }
            PathSweep(frame, CourseReader(frame, path, tolerance).read(), name, tolerance).build(profile)
        }

    /**
     * [profile], drawn in [frame]'s xy plane, carried along the frame's z axis by each of [stretches] in turn, each
     * [Twist.distance] along it while turning [Twist.turn] radians right-handed about it, evenly: a helical gear is one
     * stretch, a herringbone gear two that turn opposite ways. An arc round the axis sweeps a cylinder, any other piece a
     * screwed B-spline surface; a stretch that does not turn sweeps planes and cylinders as an extrusion does. The faces
     * are named as a sweep's ([SweepRoles]), a leg to each stretch.
     */
    fun twisted(
        profile: Profile,
        frame: Frame,
        stretches: List<Twist>,
        name: String,
        tolerance: Tolerance = Tolerance.DEFAULT,
    ): Outcome<Body> = outcomeOf {
        val course = carried(profile, frame, stretches, tolerance) { before, (distance, turn) ->
            if (abs(turn) <= tolerance.angular) {
                Straight(before, frame.z * distance)
            } else {
                Screw(before, frame.origin, frame.z, distance, turn, Screw.rowsFor(turn, reach(profile), tolerance))
            }
        }
        PathSweep(frame, course, name, tolerance).build(profile)
    }

    /**
     * [profile], drawn in [frame]'s xy plane, carried along the frame's z axis by each of [stretches] in turn, each
     * [Lean.distance] along it while sliding [Lean.across] in the plane, evenly: a helical rack is one stretch, a
     * herringbone rack two that slide opposite ways. A line sweeps a plane, any other piece a ruled B-spline surface; the
     * faces are named as a sweep's ([SweepRoles]), a leg to each stretch.
     */
    fun leaning(
        profile: Profile,
        frame: Frame,
        stretches: List<Lean>,
        name: String,
        tolerance: Tolerance = Tolerance.DEFAULT,
    ): Outcome<Body> = outcomeOf {
        val course = carried(profile, frame, stretches, tolerance) { before, (distance, across) ->
            Straight(before, frame.z * distance + frame.x * across.x + frame.y * across.y)
        }
        PathSweep(frame, course, name, tolerance).build(profile)
    }

    /**
     * The course [profile] is swept along: the legs [leg] makes of each of [stretches] along [frame]'s z axis, each leg
     * starting where the one before ends.
     */
    private fun <S : Stretch> carried(
        profile: Profile,
        frame: Frame,
        stretches: List<S>,
        tolerance: Tolerance,
        leg: (Transform, S) -> Leg,
    ): Course {
        val finite = stretches.all(Stretch::isFinite) && profile.loops.all { it.isFinite }
        if (stretches.isEmpty() || !finite) {
            fail(
                FailureKind.INVALID_INPUT,
                "an extrusion's stretches or profile are not finite numbers",
                at = listOf(frame.origin),
                remedy = "check its sizes",
            )
        }
        stretches.firstOrNull { it.distance <= tolerance.linear }?.let {
            fail(
                FailureKind.INVALID_INPUT,
                Message.say("a stretch of an extrusion of {} has no length", Message.Size.Length(it.distance)),
                fix = Message.say("use a distance larger than {}", Message.Size.Length(tolerance.linear)),
            )
        }
        val legs = ArrayList<Leg>(stretches.size)
        var before = Transform.IDENTITY
        for (stretch in stretches) {
            val next = leg(before, stretch)
            legs += next
            before = next.motion(1.0)
        }
        return Course(legs, false, true, emptyMap(), before)
    }

    /** As far from its frame's origin as any corner, circle or control point of [profile], which bounds all of it. */
    private fun reach(profile: Profile): Double = profile.loops.maxOf { loop ->
        (loop.points() + ((loop as? ProfileLoop.Path)?.segments?.flatMap(Segment::places)).orEmpty()).maxOf { it.length }
    }
}

/** A stretch of a twisted extrusion: [distance] along its axis, turning [turn] radians about it. */
data class Twist(override val distance: Double, val turn: Double) : Stretch {
    override val isFinite: Boolean get() = distance.isFinite() && turn.isFinite()
}

/** A stretch of a leaning extrusion: [distance] along its axis, sliding [across] in its profile's plane. */
data class Lean(override val distance: Double, val across: Vec2) : Stretch {
    override val isFinite: Boolean get() = distance.isFinite() && across.x.isFinite() && across.y.isFinite()
}

/** A stretch of an extrusion that moves its profile as it goes: [distance] along the extrusion's axis. */
sealed interface Stretch {
    val distance: Double

    val isFinite: Boolean
}

/** A line in a profile's plane, in its frame's xy coordinates: through [point], along [direction]. */
data class Axis2(val point: Vec2, val direction: Vec2)

/** The loop's points: its corners, and a circle's centre and the ends of its across. */
private fun ProfileLoop.points(): List<Vec2> = when (this) {
    is ProfileLoop.Path -> listOf(start) + segments.flatMap { segment ->
        when (segment) {
            is Segment.LineTo -> listOf(segment.end)
            is Segment.ArcTo -> listOf(segment.end, segment.centre)
            is Segment.CurveTo -> segment.places()
        }
    }
    is ProfileLoop.Round -> listOf(
        centre,
        centre + Vec2(radius, 0.0),
        centre - Vec2(radius, 0.0),
        centre + Vec2(0.0, radius),
        centre - Vec2(0.0, radius),
    )
}

/** The profile with every point moved by [map], its arcs turning the other way where [mirrored]. */
private fun Profile.mapped(map: (Vec2) -> Vec2, mirrored: Boolean): Profile {
    fun loop(loop: ProfileLoop): ProfileLoop = when (loop) {
        is ProfileLoop.Round -> ProfileLoop.Round(map(loop.centre), loop.radius, loop.counterclockwise != mirrored)
        is ProfileLoop.Path -> ProfileLoop.Path(
            map(loop.start),
            loop.segments.map { segment ->
                when (segment) {
                    is Segment.LineTo -> Segment.LineTo(map(segment.end))
                    is Segment.ArcTo -> Segment.ArcTo(map(segment.end), map(segment.centre), segment.counterclockwise != mirrored)
                    is Segment.CurveTo -> Segment.CurveTo(
                        map(segment.end),
                        segment.curve.copy(points = segment.curve.points.map { map(Vec2(it.x, it.y)).let { p -> Vec3(p.x, p.y, 0.0) } }),
                    )
                }
            },
        )
    }
    return Profile(loop(outer), holes.map(::loop))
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
            fail(FailureKind.INVALID_INPUT, Message.say("a circle of radius {} is a point", Message.Size.Length(loop.radius)))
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

        is Segment.CurveTo -> {
            val curve = lifted(segment.curve, lift)
            Coedge(Edge(curve, curve.from, curve.to, start, end), true)
        }
    }

    /** [curve], drawn in the profile's plane, in space: on the frame, moved by [lift]. */
    private fun lifted(curve: BSplineCurve, lift: Vec3): BSplineCurve =
        curve.copy(points = curve.points.map { point(Vec2(it.x, it.y)) + lift })

    private fun sideFace(segment: Segment, from: Vec2, loop: Loop, name: FaceName): Face = when (segment) {
        is Segment.LineTo -> {
            val along = (point(segment.end) - point(from)).normalized()
            Face(Plane(Frame(point(from), along, frame.z)), forward = true, listOf(loop), name)
        }

        is Segment.ArcTo -> {
            val axisFrame = Frame(point(segment.centre), frame.x, frame.y)
            Face(Cylinder(axisFrame, from.distanceTo(segment.centre)), segment.counterclockwise, listOf(loop), name)
        }

        // Ruled up from the curve: along it in u, up the extrusion in v, so its normal, u across v, faces out of the loop.
        is Segment.CurveTo -> {
            val curve = lifted(segment.curve, Vec3.ZERO)
            val wall = BSplineSurface(
                curve.degree,
                1,
                curve.knots,
                listOf(0.0, 0.0, 1.0, 1.0),
                curve.points.map { listOf(it, it + up) },
                curve.weights?.map { listOf(it, it) },
            )
            Face(wall, forward = true, listOf(loop), name)
        }
    }
}
