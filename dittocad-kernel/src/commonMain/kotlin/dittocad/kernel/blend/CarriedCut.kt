package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.runOnReach
import dittocad.kernel.boolean.unionSeeingAdded
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.creasesSince
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.KERNEL_STOPPED
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Parabola
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.hasBorder
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.heldOn
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * A fillet of one edge between any two faces, its ends decided by a cut and not by what stands at them. The ball
 * rolled between the two faces' surfaces is carried on past both ends of the edge, as far as its path goes. What it
 * cannot reach, between the two surfaces and the ball's, is one wedge. The solid less the lump of it that the wedge holds
 * along the edge is the fillet, whatever faces the wedge crosses on its way out of the solid: a face the edge ends on,
 * an edge it runs on into, a rim, the rest of a split edge. An inside edge is filled the same way: the wedge's lump
 * outside the solid along the edge is added. The wedge stops at an end of the edge only where it would run on into the
 * solid's own volume (or, filling, out of it): there it ends square to the ball's path.
 */
internal class CarriedCut(
    private val body: Body,
    private val joints: Set<Vertex>,
    private val ball: RollingBall,
    private val name: String,
    private val tolerance: Tolerance,
    private val mode: Mode = Mode.PLAIN,
    /** How far past the edge's ends the wedge is carried round a closed path ([Mode.ONWARD]). */
    private val roundPast: Double = 0.0,
    private val grown: GrownBack? = null,
    private val memo: CutMemo? = null,
) {
    internal enum class Mode(val curvedCarry: Boolean, val useSpline: Boolean, val onward: Boolean = false) {
        PLAIN(false, false),
        CURVED(true, false),
        SPLINE(false, true),
        CURVED_SPLINE(true, true),

        /** Carried on as far as the path goes, however much further than the ball it takes of the solid past an end ([goneOn]). */
        ONWARD(true, false, onward = true),

        /** Carried on as [ONWARD], past the sides of its faces too, for [filledWithin] to hold it to a hollow. */
        FILLING(true, true, onward = true),

        /** Carried on no further than the ball's own size, as over a face it comes to past its own ([RunEnds]). */
        BESIDE(true, false, onward = true),
    }

    private val curvedCarry: Boolean get() = mode.curvedCarry
    private val useSpline: Boolean get() = mode.useSpline
    private val effectiveSpline: Boolean
        get() = useSpline && (ball.surface is Pipe || listOf(ball.firstContact, ball.secondContact).any(::isPathContact))
    private val edge = ball.edge

    // The faces the ball rolls on, and the edge's own where it passes over one whole onto the next.
    private val own = (listOf(ball.first, ball.second) + body.facesOn(edge)).mapTo(LinkedHashSet()) { it.name }
    private val size = ball.size
    val path = ball.path
    private val convex = ball.convex
    private val blendName = FaceName(listOf(ball.first.name.value, ball.second.name.value).sorted().joinToString("|", "$name[", "]"))
    private val wedgeBuilder by lazy { CarriedPipeWedge(ball, name, blendName, tolerance, useSpline, pastBorders = mode == Mode.FILLING) }

    private val quarter = 0.25
    private val half = 0.5
    private val two = 2.0
    private val three = 3.0
    private val four = 4.0
    private val gapShare = 0.4
    private val shallowLowRad = 0.5 * PI / 180.0
    private val shallowHighRad = 10.0 * PI / 180.0

    private fun isPathContact(contact: Curve): Boolean = contact is ContactCurve && contact.spine === path

    private fun speed(at: Double): Double = path.derivative(at).length

    /** The path's parameters at the edge's two ends, in order, the edge's middle between them. */
    private fun span(): Pair<Double, Double> {
        val (startAt, endAt) = path.parameter(edge.startVertex.position) to path.parameter(edge.endVertex.position)
        val period = path.period ?: return minOf(startAt, endAt) to maxOf(startAt, endAt)
        if (edge.isClosed) return startAt to startAt + period
        val ahead = (path.parameter(edge.midpoint) - startAt).mod(period) <= (endAt - startAt).mod(period)
        return if (ahead) startAt to startAt + (endAt - startAt).mod(period) else endAt to endAt + (startAt - endAt).mod(period)
    }

    /** How long a closed path is past the edge, at its pace where the edge starts; nothing for an open one. */
    private val restRound: Double get() = span().let { (from, to) -> path.period?.let { (it - (to - from)) * speed(from) } ?: 0.0 }

    private fun clampsAtEnd(): Boolean {
        val (from, to) = span()
        return listOf(ball.first.surface, ball.second.surface).any { s ->
            s is BSplineSurface && (s.beyond(path.point(from)) > tolerance.linear || s.beyond(path.point(to)) > tolerance.linear)
        }
    }

    private fun endAt(at: Double): Vertex {
        val there = path.point(at)
        return besideEnds.minBy { (_, centre) -> centre.distanceTo(there) }.first
    }

    /** The edge's ends, each with the centre of the ball beside it. */
    private val besideEnds: List<Pair<Vertex, Vec3>> by lazy {
        listOf(edge.startVertex, edge.endVertex).map { it to path.point(path.parameter(it.position)) }
    }

    private val traced = (path as? IntersectionCurve)?.takeIf { it.period == null }

    /**
     * How far, in the path's parameter, the wedge can be carried past one end along [way]: to where a line leaves the
     * solid's box, half the [rest] of a closed path, no further along any other.
     */
    private fun room(at: Double, way: Double, rest: Double?): Double = when {
        path is Line && (edge.curve is Line || mode == Mode.ONWARD) -> {
            val from = path.point(at)
            val heading = path.derivative(at) * way
            val corners = body.bounds.let { (minB, maxB) ->
                listOf(minB.x, maxB.x).flatMap { x ->
                    listOf(minB.y, maxB.y).flatMap { y -> listOf(minB.z, maxB.z).map { z -> Vec3(x, y, z) } }
                }
            }
            (corners.maxOf { (it - from) dot heading.normalized() }.coerceAtLeast(0.0) + size) / heading.length
        }
        rest != null && roundPast > 0.0 -> roundPast / speed(at)
        rest != null && edge.curve.period != null ->
            if (ending.isNotEmpty()) rest / two else periodicCarry(at, rest)
        mode.onward && traced != null -> goingOver(traced.knots, at, way)
        mode == Mode.BESIDE -> size / speed(at)
        curvedCarry && path is Parabola -> speed(at).takeIf { it > tolerance.linear }?.let { size * four / it } ?: 0.0
        curvedCarry && traced != null -> clearOf(traced.knots, at, way)
        else -> 0.0
    }

    /**
     * How far past [at] the path goes at all, or, [Mode.BESIDE] or by a face that ends at its borders, its own radius if that is less:
     * past them such a face is known by its last span alone, and is followed no further than the ball needs to clear the end.
     */
    private fun goingOver(knots: List<Double>, at: Double, way: Double): Double {
        val left = if (way > 0) knots.last() - at else at - knots.first()
        val bordered = mode == Mode.BESIDE || listOf(ball.first, ball.second).any { it.surface.hasBorder }
        return if (bordered) min(left, (grown?.reach ?: size) / speed(at)) else left
    }

    /**
     * How far past an open periodic edge's end [at] the wedge carries when no wall ends it: far enough to
     * clear the end faces at [at], never so far that the two end caps meet round the circle.
     */
    private fun periodicCarry(at: Double, rest: Double): Double {
        val (from, to) = span()
        val spd = speed(at)
        if (spd <= tolerance.linear) return 0.0
        return min(rest / three, max(size * four / spd, (to - from) * half))
    }

    private fun clearOf(knots: List<Double>, at: Double, way: Double): Double = clearing(knots, at, way).first

    /** How far past [at] the centre first stands clear, and whether the path ends before it does. */
    private fun clearing(knots: List<Double>, at: Double, way: Double): Pair<Double, Boolean> {
        val vertex = endAt(at)
        val heading = path.derivative(at) * way
        // A wall the path runs into ends the wedge where it stands ([ending]); the faces the path leaves through are passed.
        val ends = body.facesAt[vertex].orEmpty().filter { it.name !in own && (it.normalAt(vertex.position) dot heading) > 0.0 }
        if (ends.isEmpty()) {
            val step = if (!blockedAt(at)) 0.0 else size / speed(at)
            val bound = if (way > 0) knots.last() - at else at - knots.first()
            return minOf(step, maxOf(bound, 0.0)) to false
        }
        val out = { p: Vec3 -> ends.all { it.surface.signedDistance(p) * (if (it.forward) 1.0 else -1.0) >= size } }
        val ahead = (if (way > 0) knots else knots.asReversed()).filter { (it - at) * way > 0.0 }
        val clear = ahead.firstOrNull { out(path.point(it)) }
        return (clear?.let { abs(it - at) } ?: 0.0) to (clear == null)
    }

    /** The free ends of a curved open path, each as its parameter and the way past it. */
    private val curvedEnds: List<Pair<Double, Double>> by lazy {
        val open = curvedCarry && path is IntersectionCurve && path.period == null
        if (!open) emptyList() else span().let { (from, to) -> listOf(from to -1.0, to to 1.0) }.filter { (at, _) -> endAt(at) !in joints }
    }

    /** Whether the wedge differs from one ended square: carried past an end along a curved path, or let by a wall alongside. */
    val carries: Boolean by lazy {
        ending.size != walls.size ||
            (curvedCarry && path is Parabola) ||
            curvedEnds.any { (at, way) -> clearOf((path as IntersectionCurve).knots, at, way) > 0.0 }
    }

    /** Whether the path stops at a B-spline face's border before the ball clears an end: its faces must run on. */
    val runsOut: Boolean by lazy {
        listOf(ball.first, ball.second).any { it.surface is BSplineSurface } &&
            curvedEnds.any { (at, way) -> clearing((path as IntersectionCurve).knots, at, way).second }
    }

    /**
     * Whether [other] stands in the ball's way across the edge [between] it and [face]: at an inside corner there, or,
     * filling, an outside one. A face [face] runs on into smoothly does not, but a flat one beside an end the blend
     * stops at, filling: the solid lies behind it, where nothing is to be filled.
     */
    private fun stands(other: Face, face: Face, between: Edge): Boolean {
        val uses = face.loops.flatMap(Loop::coedges).firstOrNull { it.edge === between } ?: return false
        val at = between.midpoint
        val runs = between.curve.derivative((between.start + between.end) * half).normalized() * (if (uses.forward) 1.0 else -1.0)
        val rise = (face.normalAt(at) cross runs) dot other.normalAt(at)
        val stopsThere = !convex && other.surface is Plane && between.startVertex !in joints && between.endVertex !in joints
        return (if (convex) rise else -rise) > (if (stopsThere) -tolerance.angular else tolerance.angular)
    }

    private val stops by lazy {
        val straight = path is Line && edge.curve is Line
        if (mode == Mode.PLAIN && straight && !ball.turns) {
            listOf(edge.startVertex, edge.endVertex).filterNot { it in joints }.mapNotNull { end ->
                RoundStop.of(body, ball, end, tolerance)?.let { end to it }
            }.toMap()
        } else {
            emptyMap()
        }
    }

    /** The faces that end the wedge, except those it rolls by. */
    private val ending: List<Face> by lazy { walls.filterNot { curvedCarry && alongside(it) } }

    /**
     * The faces beside either of the wedge's two faces across an inside corner (filling, an outside one), which stand
     * in the ball's way, the whole edge lying to one side of each: the flat ones, and round ones covering a section ([stops]) or where an edge
     * ends on such a wall at both ends ([roundWalled]), and the countersinks beside the edge's end ([countersinks]).
     */
    private val walls: List<Face> by lazy {
        val standing = listOf(ball.first, ball.second).flatMap { face ->
            face.edges.filter { it !== edge }.flatMap { between ->
                body.facesOn(between).filter { other ->
                    other.name !in own && standsWhole(other.surface) && stands(other, face, between)
                }
            }
        }.distinct().filter { wall ->
            val corner = corners[wall]
            // An end of the edge that is a corner of the wall lies on it, however far off a file wrote it.
            val apart = listOf(edge.startVertex, edge.endVertex).filter { wall !in endsOn(it) }.map { it.position } + edge.midpoint
            apart.all { if (corner != null) !corner.holdsBack(it, tolerance) else ahead(wall, it) >= -tolerance.linear }
        }
        val (sinks, others) = standing.partition { it.surface is Cone }
        val round = roundWalled(others)
        (others.filter { it.surface is Plane || round } + countersinks(sinks) + stops.values.map { it.wall }).distinct()
    }

    private fun standsWhole(surface: Surface): Boolean = surface is Plane || surface is Cylinder || surface is Cone || surface is Torus

    /**
     * Those of the cones [sinks] that trim what fills a straight inside edge: the flanks of a countersink that run out to
     * a corner of the flat face the edge ends on, and leave that face less than the filling's end.
     */
    private fun countersinks(sinks: List<Face>): List<Face> {
        if (convex || edge.curve !is Line || mode != Mode.PLAIN) return emptyList()
        val ends = listOf(edge.startVertex, edge.endVertex).flatMap(::endsOn).filter { it.name !in own && it.surface is Plane }
        val corners = ends.flatMapTo(LinkedHashSet()) { end -> end.edges.flatMap { listOf(it.startVertex, it.endVertex) } }
        return sinks.filter { sink -> sink.edges.any { it.startVertex in corners || it.endVertex in corners } }
    }

    /** Whether the ball rolls on faces of closed forms only. */
    private val ofClosedForms: Boolean
        get() = listOf(ball.first, ball.second).all {
            it.surface.let { s -> s is Plane || s is Cylinder || s is Cone || s is Sphere || s is Torus }
        }

    private fun endsOn(end: Vertex): List<Face> = body.facesAt[end].orEmpty()

    /** The round walls that round a corner of a pocket the wedge, emptying, runs into. */
    private val corners: Map<Face, RoundCorner> by lazy {
        if (!convex) return@lazy emptyMap()
        listOf(ball.first, ball.second).filter { it.surface is Plane }.flatMap { face ->
            face.edges.filter { it !== edge }.flatMap { rim ->
                body.facesOn(rim).filter { it.name !in own }.mapNotNull { wall -> RoundCorner.of(wall, rim)?.let { wall to it } }
            }
        }.toMap()
    }

    /**
     * Whether the round walls among [standing] end the wedge: where the wedge is of closed forms, which meet a cylinder
     * in curves known outright while a rolled or fitted wedge's are followed step by step, and where a wall stands at
     * each end of the edge. Past an end with no wall the edge's curve runs on, and a wedge carried round to the wall
     * from behind would take what lies along it there. A cut carried [Mode.ONWARD] runs on past such walls, a filling does not:
     * past one there is nothing for it to lie on.
     */
    private fun roundWalled(standing: List<Face>): Boolean = (mode == Mode.PLAIN || (mode == Mode.ONWARD && !convex)) &&
        ofClosedForms &&
        listOf(edge.startVertex, edge.endVertex).all { end -> standing.any { it in endsOn(end) } }

    // A wall square to the edge at both ends and not parallel to either blend face does not stand in the ball's way.
    private fun alongside(wall: Face): Boolean {
        val mid = edge.midpoint
        val wn = wall.normalAt(mid)
        val parallelToBlend = listOf(ball.first, ball.second).any {
            it.surface is Plane && (wn cross it.normalAt(mid)).length <= tolerance.angular
        }
        return !parallelToBlend && listOf(edge.start, edge.end).all { t ->
            val way = edge.curve.derivative(t).normalized()
            abs(wall.normalAt(edge.curve.point(t)) dot way) <= tolerance.angular
        }
    }

    /** The [ending] faces, one of those that lie on one surface: as many pieces of a ring's groove end the wedge as one does. */
    private val endingOnce: List<Face> by lazy {
        ending.fold(emptyList()) { once, wall ->
            val met = once.any { it.forward == wall.forward && it.surface.coincidesWith(wall.surface, tolerance, edge.midpoint) }
            if (met) once else once + wall
        }
    }

    /** [tool] less what of it lies past each of the [ending] faces' surfaces; one they leave nothing of is refused. */
    private fun ended(tool: Body): Body = endingOnce.fold(tool) { left, wall ->
        val plane = wall.surface as? Plane
        val kept = if (plane == null) {
            endedRound(left, wall)
        } else {
            left.lessPast(plane, plane.frame.z * (if (wall.forward == convex) 1.0 else -1.0), "$name.past", tolerance)
        }
        kept.takeUnless { it.isEmpty } ?: aside()
    }

    /**
     * [left] less what of it lies past the round [wall]: behind a wall round a boss, what is within its cylinder or cone,
     * and behind the wall of a bore or a countersink, what is outside it.
     */
    private fun endedRound(left: Body, wall: Face): Body {
        corners[wall]?.let { corner ->
            val box = left.bounds
            val reach = box.size.length + (box.center - (wall.surface as Cylinder).frame.origin).length
            return Booleans.subtract(left, corner.behind(reach, "$name.past", tolerance), tolerance).orFail()
        }
        val whole = WholeRound.solid(wall.surface, left, "$name.past", tolerance)
        // The solid lies within the round where the wall faces out from its axis, the wedge emptying, or in to it, filling.
        val within = wall.forward == convex
        return if (within) Booleans.subtract(left, whole, tolerance).orFail() else Booleans.intersect(left, whole, tolerance).orFail()
    }

    private fun holdsEdge(lump: Body): Boolean = lump.bounds.contains(edge.midpoint, maxOf(tolerance.linear, body.fit))

    /** The solid cut or filled by all of [tool], and the lumps the tool holds of the solid, or, filling, holds outside it. */
    private fun cut(on: Body, tool: Body): Pair<Body, List<Body>> = if (convex) {
        val (made, taken) = Booleans.subtractSeeingTaken(on, tool, tolerance).orFail()
        made to taken.ifEmpty { Booleans.intersect(on, tool, tolerance).orFail().shells.map { Body(it) } }
    } else {
        unionSeeingAdded(on, tool, tolerance).orFail()
    }

    private fun aside(): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a blend past pieces of the body that lie side by side along its edge is not built yet",
        listOf(edge.midpoint),
        listOf(ball.first.name, ball.second.name),
    )

    private class Tried(val made: Body, val pastLow: Boolean, val pastHigh: Boolean, val isolated: Boolean)

    private class AttemptLog(val run: List<CarriedCut>) {
        val seen = LinkedHashSet<Triple<Double, Double, Boolean>>()
        var firstFailed: Outcome.Failed? = null
    }

    private fun tryRun(on: Body, log: AttemptLog, stopLow: Boolean, stopHigh: Boolean): Outcome<Tried>? {
        stillWanted()
        val c = carry(stopLow, stopHigh)
        if (!log.seen.add(Triple(c.low, c.high, wholeRim(c)))) return null
        val out = outcomeOf { tried(on, c, stopLow, stopHigh, log.run) }
        if (out is Outcome.Failed && log.firstFailed == null) log.firstFailed = out
        return out
    }

    private fun cleanResult(out: Outcome<Tried>?): Body? = (out as? Outcome.Done)?.value?.takeIf { !it.pastLow && !it.pastHigh }?.made

    /**
     * Whether the wedge, carried on past both ends of the edge, ends flat in the midst of the part it cuts away, or, filling, of
     * the air, on the near side of every wall that ends it: that end then stands in the fillet. Asked at places all over its
     * section, each on a way out from the ball's centre between the ball and the two faces' tangents, and far cheaper than a cut.
     */
    fun endsStanding(): Boolean {
        val carry = carry(stopLow = false, stopHigh = false)
        val taken = if (convex) Containment.INSIDE else Containment.OUTSIDE
        return listOfNotNull(carry.low.takeIf { it < carry.from }, carry.high.takeIf { it > carry.to }).any { at ->
            val centre = path.point(at)
            val (one, other) = listOf(ball.firstContact, ball.secondContact).map { (it.point(it.parameter(centre)) - centre).normalized() }
            sectionWays.map { (by, across) -> (one * by + other * across).normalized() }.any { way ->
                val out = 1.0 / maxOf(way dot one, way dot other) - 1.0
                sectionShares.any { share ->
                    val place = centre + way * (size * (1.0 + out * share))
                    ending.all { stopsPast(it, place) } && body.locate(place, tolerance) == taken
                }
            }
        }
    }

    private val sectionWays = listOf(1.0 to 1.0, 2.0 to 1.0, 1.0 to 2.0, 5.0 to 1.0, 1.0 to 5.0)
    private val sectionShares = listOf(0.5, 0.15, 0.85)

    /** Whether the wedge reaches [place] before the [wall] that ends it. */
    private fun stopsPast(wall: Face, place: Vec3): Boolean =
        corners[wall]?.let { !it.holdsBack(place, tolerance) } ?: (ahead(wall, place) > 0.0)

    /** How far [p] lies before [wall], on the side the wedge comes from. */
    private fun ahead(wall: Face, p: Vec3): Double =
        wall.surface.signedDistance(p) * (if (wall.forward) 1.0 else -1.0) * (if (convex) 1.0 else -1.0)

    /**
     * [on] with the edge filleted. The wedge is carried on past each free end; where the lump it then takes reaches
     * further past that end than the ball's own radius, it has run on into the volume there, and the cut is made again
     * with the wedge stopped at that end.
     */
    fun result(on: Body): Body = result(on, emptyList())

    private fun result(on: Body, run: List<CarriedCut>): Body {
        stillWanted()
        if (!ball.turns) {
            val revolved = memo?.ring(on, ball) { CarriedRevolvedRing(ball, blendName, tolerance).build(on) }
                ?: CarriedRevolvedRing(ball, blendName, tolerance).build(on)
            revolved?.let { return it }
        }
        val log = AttemptLog(run)
        if (!convex) {
            // Of a fillet in pieces, what one leaves standing of its wedge the next may cover.
            tryConcaveStopped(on, log)?.takeUnless { mode == Mode.ONWARD && joints.isEmpty() && wedgeFaces(it) > 0 }?.let { return it }
        }
        val open = carry(stopLow = false, stopHigh = false)
        val noCarry = !wholeRim(open) && open.low == open.from && open.high == open.to
        return (if (noCarry) stoppedLeast(on, log) else null) ?: carriedOutcome(on, log, tryStopped = !noCarry)
    }

    private fun carriedOutcome(on: Body, log: AttemptLog, tryStopped: Boolean): Body {
        val firstTry = tryRun(on, log, stopLow = false, stopHigh = false)
        val picked = resolveCarried(on, log, firstTry)
            ?: (if (tryStopped) stoppedLeast(on, log) else null)
            ?: (firstTry as? Outcome.Done)?.value?.takeIf { it.isolated }?.made
        return picked ?: run {
            if (firstTry is Outcome.Done) aside()
            log.firstFailed?.orFail()
            aside()
        }
    }

    /** [on] with what of the wedge, carried on past both ends of the edge, lies in [hollow] added; null where none does. */
    fun filledWithin(on: Body, hollow: Body): Body? {
        val carry = carry(stopLow = false, stopHigh = false)
        val filling = Booleans.intersect(hollow, wedgeBuilder.wedge(carry.low, carry.high), tolerance).orFail()
        return filling.takeUnless { it.isEmpty }?.let { Booleans.union(on, it, tolerance).orFail() }
    }

    private fun tryConcaveStopped(on: Body, log: AttemptLog): Body? {
        val stopped = cleanResult(tryRun(on, log, stopLow = true, stopHigh = true)) ?: return null
        if (mode == Mode.ONWARD && wedgeFaces(stopped) > 0) {
            return (tryRun(on, log, stopLow = false, stopHigh = false) as? Outcome.Done)?.value?.made ?: stopped
        }
        if (!hasShallowCapCrease(stopped)) return stopped
        val carried = (tryRun(on, log, stopLow = false, stopHigh = false) as? Outcome.Done)?.value
        val better = carried?.takeIf { it.isolated && !hasShallowCapCrease(it.made) && withinBox(on, it.made) }?.made
        return better ?: stopped
    }

    private fun resolveCarried(on: Body, log: AttemptLog, firstTry: Outcome<Tried>?): Body? {
        val carried = (firstTry as? Outcome.Done)?.value ?: return null
        if (!carried.pastLow && !carried.pastHigh) return carried.made
        return cleanResult(tryRun(on, log, carried.pastLow, carried.pastHigh))
    }

    /** The cut stopped at both ends, or carried on past one where that leaves fewer of the wedge's own sides and ends. */
    private fun stoppedLeast(on: Body, log: AttemptLog): Body? {
        val stopped = cleanResult(tryRun(on, log, stopLow = true, stopHigh = true)) ?: return tryAsymmetric(on, log).firstOrNull()
        if (!convex || wedgeFaces(stopped) == 0) return stopped
        return (sequenceOf(stopped) + tryAsymmetric(on, log)).minBy(::wedgeFaces)
    }

    private fun wedgeFaces(made: Body): Int = WEDGE_FACES.count { made.faceNamed(FaceName(name + it)) != null }

    private fun tryAsymmetric(on: Body, log: AttemptLog): Sequence<Body> {
        if (edge.isClosed) return emptySequence()
        val open = carry(stopLow = false, stopHigh = false)
        val asym = listOfNotNull(
            (false to true).takeIf { open.freeLow && open.low < open.from - tolerance.linear },
            (true to false).takeIf { open.freeHigh && open.high > open.to + tolerance.linear },
        )
        return asym.asSequence().mapNotNull { (sLow, sHigh) -> cleanResult(tryRun(on, log, sLow, sHigh)) }
    }

    private fun hasShallowCapCrease(made: Body): Boolean {
        val caps = listOfNotNull(made.faceNamed(FaceName("$name.low")), made.faceNamed(FaceName("$name.high")))
        val minCos = cos(shallowHighRad)
        val maxCos = cos(shallowLowRad)
        return caps.any { cap ->
            cap.edges.any { e ->
                val pair = made.facesOn(e)
                if (pair.size != 2) return@any false
                val at = e.midpoint
                val dot = (pair[0].normalAt(at) dot pair[1].normalAt(at)).coerceIn(-1.0, 1.0)
                dot > minCos && dot < maxCos
            }
        }
    }

    private fun withinBox(on: Body, made: Body): Boolean {
        val was = on.extent
        val margin = tolerance.linear + on.strayMost
        val added = made.descent?.takeIf { it.from === on.answers }?.added ?: return true
        val facesIn = added.all { was.contains(it.bounds.min, size) && was.contains(it.bounds.max, size) }
        return facesIn && added.flatMap { it.edges }.distinct().all {
            was.contains(it.startVertex.position, margin) &&
                was.contains(it.endVertex.position, margin) &&
                was.contains(it.midpoint, margin)
        }
    }

    private fun reached(lumps: List<Body>, middle: Double): List<Double> = lumps.flatMap { it.vertices }.map { vertex ->
        val at = path.parameter(vertex.position)
        path.period?.let { at + it * round((middle - at) / it) } ?: at
    }

    private class Carry(val from: Double, val to: Double, val low: Double, val high: Double, val freeLow: Boolean, val freeHigh: Boolean)

    private fun blockedAt(at: Double): Boolean {
        if (ending.isEmpty()) return false
        val vertex = endAt(at)
        val atEnd = body.facesAt[vertex].orEmpty().toSet()
        val nearWalls = ending.filter { it in atEnd }.ifEmpty { ending }
        val rawT = path.derivative(at)
        if (rawT.length <= tolerance.linear) return true
        val tangent = rawT.normalized()
        return nearWalls.any { wall -> abs(wall.normalAt(vertex.position) dot tangent) > tolerance.angular }
    }

    private fun endPast(at: Double, way: Double, free: Boolean, rest: Double?): Double {
        val stop = stops[endAt(at)]
        val raw = when {
            stop != null -> at + way * stop.reach / speed(at)
            endAt(at) in joints -> at
            free -> at + way * room(at, way, rest)
            !blockedAt(at) -> at
            else -> at + way * size / speed(at)
        }
        val open = (path as? IntersectionCurve)?.takeIf { it.period == null } ?: return raw
        return raw.coerceIn(open.knots.first(), open.knots.last())
    }

    private fun carry(stopLow: Boolean, stopHigh: Boolean): Carry {
        val (from, to) = span()
        val rest = path.period?.let { it - (to - from) }
        fun free(at: Double, stopped: Boolean): Boolean {
            val end = endAt(at)
            return end !in joints && end !in stops && (edge.isClosed || !stopped)
        }
        val freeLow = free(from, stopLow)
        val freeHigh = free(to, stopHigh)
        return Carry(from, to, endPast(from, -1.0, freeLow, rest), endPast(to, 1.0, freeHigh, rest), freeLow, freeHigh)
    }

    private fun wholeRim(carry: Carry): Boolean =
        path.period != null && (edge.isClosed || (carry.freeLow && carry.freeHigh && ending.isNotEmpty() && edge.curve.period != null))

    private fun cutTool(on: Body, low: Double, high: Double, whole: Boolean): Pair<Body, Pair<Body, List<Body>>> {
        val compute = {
            val wedge = ended(if (whole) wedgeBuilder.ring() else wedgeBuilder.wedge(low, high))
            val tool = grown?.ended(wedge, tolerance) ?: wedge
            tool to cut(on, tool)
        }
        val active = memo?.takeIf { grown == null && mode != Mode.FILLING } ?: return compute()
        val key = CutKey(on, ball, effectiveSpline, endingOnce, if (whole) 0.0 else low, if (whole) 0.0 else high, whole)
        return active.cut(key, compute)
    }

    private fun tried(on: Body, carry: Carry, stopLow: Boolean, stopHigh: Boolean, run: List<CarriedCut>): Tried {
        val whole = wholeRim(carry)
        val (tool, result) = cutTool(on, carry.low, carry.high, whole)
        val (made, lumps) = result
        val mine = lumps.filter(::holdsEdge)
        if (mine.isEmpty() && lumps.isNotEmpty()) aside()
        val ends = reached(mine, (carry.from + carry.to) * half)
        val (pastLow, pastHigh) = pastFlags(carry, ends, whole)
        val allMine = mine.size == lumps.size
        val done = if (allMine || pastLow || pastHigh) made else resolveExtraLumps(on, tool, mine to lumps, carry to ends, whole)
        val clean = if (!pastLow && !pastHigh) trimmedAtSmoothRims(on, done, carry, stopLow to stopHigh, run) else done
        return Tried(clean, pastLow, pastHigh, allMine || (!pastLow && !pastHigh))
    }

    private fun rimPlanes(on: Body, done: Body, carry: Carry, stopLow: Boolean, stopHigh: Boolean): List<Pair<Plane, Vec3>> {
        if (!convex || wholeRim(carry)) return emptyList()
        val ends = listOfNotNull(endAt(carry.from).takeIf { stopLow }, endAt(carry.to).takeIf { stopHigh })
        return if (ends.isEmpty() || !done.foldsCutter(on, name)) emptyList() else ends.flatMap(::smoothRimPlanes)
    }

    /**
     * [on] cut by the wedge clipped at each stopped end's smooth rim plane when [done] folded its cutter: when an edge
     * ends slantwise where a side meets a curved face smoothly, a square end cap tilts past that rim into the curved face.
     */
    private fun trimmedAtSmoothRims(on: Body, done: Body, carry: Carry, stopped: Pair<Boolean, Boolean>, run: List<CarriedCut>): Body {
        val (stopLow, stopHigh) = stopped
        val planes = rimPlanes(on, done, carry, stopLow, stopHigh)
        if (planes.isEmpty()) return done
        closedAtRims(on, done, carry, stopped, run)?.let { return it }
        val low = if (stopLow) clamped(carry.from - size / speed(carry.from)) else carry.low
        val high = if (stopHigh) clamped(carry.to + size / speed(carry.to)) else carry.high
        return outcomeOf {
            val base = ended(wedgeBuilder.wedge(low, high))
            val clipped = planes.fold(base) { left, (plane, kept) ->
                left.lessPast(plane, kept, "$name.past", tolerance).takeUnless { it.isEmpty } ?: aside()
            }
            val (made, lumps) = cut(on, grown?.ended(clipped, tolerance) ?: clipped)
            val allMine = lumps.isNotEmpty() && lumps.all(::holdsEdge)
            made.takeIf { allMine && !it.foldsCutter(on, name) && BodyCheck.wholeSince(it, listOf(on), tolerance) }
        }.orNull() ?: done
    }

    private fun closedAtRims(on: Body, done: Body, carry: Carry, stopped: Pair<Boolean, Boolean>, run: List<CarriedCut>): Body? {
        // Only the last wedge leaves no joint for another wedge to meet.
        if (run.lastOrNull() !== this) return null
        val closed = MadeUpEnds(body, run.map { it.edge }, size, name, tolerance).cleanClosure(done)
        val loneSpline = mode == Mode.SPLINE && on === body && run.size == 1
        if (closed != null || !loneSpline) return closed
        val (low, high) = stopped
        val limits = listOfNotNull((endAt(carry.from) to "low").takeIf { low }, (endAt(carry.to) to "high").takeIf { high })
        return SplineEnd(on, done, edge, name, blendName, tolerance).trimmed(listOf(ball.first, ball.second), limits)
    }

    private fun clamped(at: Double): Double =
        (path as? IntersectionCurve)?.takeIf { it.period == null }?.let { at.coerceIn(it.knots.first(), it.knots.last()) } ?: at

    private fun smoothRimPlanes(end: Vertex): List<Pair<Plane, Vec3>> {
        val along = edge.awayFrom(end)
        val other = if (end === edge.startVertex) edge.endVertex else edge.startVertex
        return listOf(ball.first, ball.second).flatMap { face ->
            face.edges.filter { it !== edge && (it.startVertex === end || it.endVertex === end) }.mapNotNull { rim ->
                val next = body.facesOn(rim).singleOrNull { it !== face } ?: return@mapNotNull null
                val across = (rim.awayFrom(end) cross face.normalAt(end.position)).takeIf {
                    next.name !in own && smoothAlong(rim, face, next, tolerance) && it.length > tolerance.angular
                } ?: return@mapNotNull null
                val unit = across.normalized()
                val kept = if ((unit dot along) >= 0.0) unit else -unit
                (Plane(Frame.fromZ(end.position, kept)) to kept).takeIf {
                    (kept dot along) > tolerance.angular && ((other.position - end.position) dot kept) > tolerance.linear
                }
            }
        }
    }

    private fun pastFlags(carry: Carry, ends: List<Double>, whole: Boolean): Pair<Boolean, Boolean> {
        if (mode.onward) return false to false
        val slack = { at: Double -> (size + maxOf(tolerance.linear, body.fit)) / speed(at) }
        val pastLow = !whole && carry.freeLow && ends.any { it < carry.from - slack(carry.from) }
        val pastHigh = !whole && carry.freeHigh && ends.any { it > carry.to + slack(carry.to) }
        return pastLow to pastHigh
    }

    private fun resolveExtraLumps(
        on: Body,
        tool: Body,
        lumps: Pair<List<Body>, List<Body>>,
        range: Pair<Carry, List<Double>>,
        whole: Boolean,
    ): Body = outcomeOf { again(on, range.second, range.first.low..range.first.high, whole) }.orNull()
        ?: isolatedCut(on, tool, lumps.first, lumps.second)
        ?: aside()

    private fun isolatedCut(on: Body, tool: Body, mine: List<Body>, lumps: List<Body>): Body? {
        val target = mine.singleOrNull() ?: return null
        val margin = isolationMargin(target, lumps.filter { it !== target }) ?: return null
        val clipBox = target.bounds.grown(margin)
        val sizeVec = Vec3(clipBox.maxX - clipBox.minX, clipBox.maxY - clipBox.minY, clipBox.maxZ - clipBox.minZ)
        val clipFrame = Frame(Vec3(clipBox.minX, clipBox.minY, clipBox.minZ), Vec3.X, Vec3.Y)
        val clipped = Solids.box(sizeVec, "$name.iso", clipFrame, tolerance).orNull()
            ?.let { Booleans.intersect(tool, it, tolerance).orNull() }
            ?: return null
        val (made, taken) = outcomeOf { cut(on, clipped) }.orNull() ?: return null
        return made.takeIf { taken.isNotEmpty() && taken.all(::holdsEdge) }
    }

    private fun isolationMargin(target: Body, others: List<Body>): Double? {
        val tb = target.bounds
        val gap = others.minOfOrNull { other ->
            val ob = other.bounds
            maxOf(
                maxOf(tb.minX - ob.maxX, ob.minX - tb.maxX, 0.0),
                maxOf(tb.minY - ob.maxY, ob.minY - tb.maxY, 0.0),
                maxOf(tb.minZ - ob.maxZ, ob.minZ - tb.maxZ, 0.0),
            )
        } ?: return null
        return min(size * quarter, gap * gapShare).takeIf { it > tolerance.linear * two }
    }

    /**
     * [on], where the edge is blended up to its [end], with the wedge carried on past there: only the lump it holds next to that
     * end, however much further it runs through the part.
     */
    fun past(on: Body, end: Vertex): Body {
        val carry = carry(stopLow = false, stopHigh = false)
        // An edge run on past the part's corner stops off the part: there the ball is what touches it.
        val contacts = listOf(ball.firstContact, ball.secondContact).takeIf { mode == Mode.BESIDE }.orEmpty()
        val at = contacts.map { it.point(it.parameter(end.position)) } + end.position
        val beside = { lump: Body -> at.any { lump.bounds.contains(it, maxOf(tolerance.linear, body.fit)) } }
        val (made, lumps) = cut(on, ended(wedgeBuilder.wedge(carry.low, carry.high)))
        val mine = lumps.filter(beside).ifEmpty { aside() }
        if (mine.size == lumps.size) return made
        val ends = reached(mine, (carry.from + carry.to) * half)
        val (low, high) = ends.min() - size / speed(carry.from) to ends.max() + size / speed(carry.to)
        val short = wedgeBuilder.wedge(maxOf(carry.low, min(carry.from, low)), min(carry.high, maxOf(carry.to, high)))
        val (stopped, left) = cut(on, ended(short))
        return if (left.all(beside)) stopped else aside()
    }

    private fun again(on: Body, ends: List<Double>, carried: ClosedFloatingPointRange<Double>, whole: Boolean): Body {
        val margin = { at: Double -> size / speed(at) }
        val (lowest, highest) = ends.min().let { it - margin(it) } to ends.max().let { it + margin(it) }
        val (start, end) = if (whole) lowest to highest else maxOf(carried.start, lowest) to minOf(carried.endInclusive, highest)
        if (path.period?.let { end - start >= it } == true) aside()
        val (_, result) = cutTool(on, start, end, whole = false)
        val (made, lumps) = result
        if (!lumps.all(::holdsEdge)) aside()
        return made
    }

    companion object {
        /** What a wedge's own sides and ends are called after its blend. */
        private val WEDGE_FACES = listOf(".first", ".second", ".low", ".high")

        internal data class CutKey(
            val on: Body,
            val ball: RollingBall,
            val useSpline: Boolean,
            val ending: List<Face>,
            val low: Double,
            val high: Double,
            val whole: Boolean,
        )

        /** Per-invocation memo of wedge cuts and revolved rings across fallback modes in one [of] call. */
        internal class CutMemo {
            private val cuts = LinkedHashMap<CutKey, Outcome<Pair<Body, Pair<Body, List<Body>>>>>()
            private val rings = LinkedHashMap<Pair<Body, RollingBall>, Outcome<Body?>>()

            fun cut(key: CutKey, compute: () -> Pair<Body, Pair<Body, List<Body>>>): Pair<Body, Pair<Body, List<Body>>> {
                cuts[key]?.let { return it.orFail() }
                val made = outcomeOf(compute)
                if (cacheable(made)) cuts[key] = made
                return made.orFail()
            }

            fun ring(on: Body, ball: RollingBall, compute: () -> Body?): Body? {
                val key = on to ball
                rings[key]?.let { return it.orFail() }
                val made = outcomeOf(compute)
                if (cacheable(made)) rings[key] = made
                return made.orFail()
            }

            private fun cacheable(outcome: Outcome<*>): Boolean =
                (outcome as? Outcome.Failed)?.failure?.message?.startsWith(KERNEL_STOPPED) != true
        }

        private class CutAsk(
            val body: Body,
            val joints: Set<Vertex>,
            val section: Section,
            val name: String,
            val tolerance: Tolerance,
            val over: Passed,
        ) {
            val memo = CutMemo()
        }

        /**
         * Where balls pass over a face whole: turning on its far edge ([turns]), or rolling on the face next to it ([hops]);
         * and whether to make only what the part's walls end ([trimmed]).
         */
        private class Passed(val turns: List<OverValley>, val hops: List<Hop>, val trimmed: Boolean)

        /**
         * [body] with [edges] filleted: one edge, or a run of edges each running on into the next smoothly, the ball rolling
         * on over them, one wedge to each edge, the wedges meeting square to the path where the edges join. Edges that cross
         * at plain corners ([mitresOf]) are each cut away on past them. Null where the edges are neither, or where the
         * solid so made is not sound. Each ball rolls between its edge's two faces, or, where it passes over one of them
         * whole, on that one's far edge ([turns]) or, where that one runs smoothly into the next face, on the next face
         * ([hops]). With [trimmed], only what the part's own walls can end is made, and in one way: a wedge no wall ends
         * keeps its flat ends however it is made. Edges parted by [steps], where a ball
         * rolls onto the next face, end there as at a joint.
         */
        fun of(
            body: Body,
            edges: List<Edge>,
            section: Section,
            name: String,
            asked: Tolerance,
            turns: List<OverValley> = emptyList(),
            hops: List<Hop> = emptyList(),
            trimmed: Boolean = false,
            steps: Set<Vertex> = emptySet(),
        ): Body? {
            val tolerance = asked.over(body)
            val active = (if (steps.isEmpty()) activeEdges(body, edges, section) else edges)?.takeUnless { list ->
                list.any { e -> body.facesOn(e).let { it.size == 2 && smoothAlong(e, it[0], it[1], tolerance) } }
            } ?: return null
            stillWanted()
            val joints = body.jointsOf(active, steps)
            val ask = CutAsk(body, joints, section, name, tolerance, Passed(turns, hops, trimmed))
            val reach = body.runOnReach((section as? Section.Round)?.radius ?: 0.0)
            val plain: List<CarriedCut>? = active.map { buildPiece(ask, it, Mode.CURVED, null, reach) }
            val runsOut = plain?.any { it.runsOut } == true
            val curvedReady = plain?.let { pieces ->
                outcomeOf {
                    active.zip(pieces).map { (e, cut) -> if (cut.runsOut) buildPiece(ask, e, Mode.CURVED, cut.path, reach) else cut }
                }.orNull()
            }?.takeIf { pieces -> pieces.any { it.carries } }
            val uncurved = plain?.map { CarriedCut(body, joints, it.ball, name, tolerance, Mode.PLAIN, memo = ask.memo) }
                ?: active.map { buildPiece(ask, it, Mode.PLAIN, null, reach) }
            if (trimmed && !uncurved.all { it.ofClosedForms && it.ending.isNotEmpty() }) return null
            return if (uncurved.any { it.ball.surface is Pipe }) {
                ofPipe(ask, uncurved, curvedReady, runsOut, reach)
            } else {
                ofAnalytic(ask, uncurved, curvedReady)
            }
        }

        /**
         * [body] with [edge] filleted, the ball carried on past its ends as far as its path goes over the body: the fillet's
         * one face runs on until the part's own faces cut it, over the next piece of a side a notch parts or the far branch
         * of an edge that comes back. A round face written as a rational B-spline is followed past its borders by the ball's
         * radius ([roundsRunOn]); one of any other surface that ends at its borders is not. Only where nothing of the wedge's own
         * sides and ends is left standing, and the solid is sound to the accuracy its file holds to; null otherwise.
         */
        fun goneOn(body: Body, edge: Edge, section: Section.Round, name: String, asked: Tolerance): Body? =
            if (edge.isClosed || body.facesOn(edge).size != 2) null else GoingOn(body, edge, section, name, asked).made()

        /** [goneOn] for one edge, tried in turn: on faces grown back at its ends, straight on, and over the faces that follow. */
        private class GoingOn(
            private val body: Body,
            private val edge: Edge,
            private val section: Section.Round,
            private val name: String,
            private val asked: Tolerance,
        ) {
            private val tolerance = asked.over(body)

            fun made(): Body? = GrownBack.of(body, edge, tolerance)?.let { gone(it.reach, it, it::runOn) } ?: runOn()

            private fun runOn(): Body? {
                val past = if (body.facesOn(edge).any { it.surface.hasBorder }) section.radius else body.bounds.size.length
                // A round run on so far that its weights fall to nothing is no surface: that fails, and it is not followed.
                val on = outcomeOf { body.roundsRunOn(edge, past) }.orNull() ?: return null
                return gone(past, null) { on } ?: overHops(on, past)
            }

            /** The ball followed by [past], over the body [runOn] gives, one or both ends on faces [grown] back. */
            private fun gone(past: Double, grown: GrownBack?, runOn: () -> Body?): Body? {
                val on = outcomeOf(runOn).orNull() ?: return null
                val uses = on.facesOn(edge).map { face -> face to face.loops.flatMap(Loop::coedges).first { it.edge === edge } }
                stillWanted()
                return outcomeOf {
                    val ball = RollingBall(edge, uses, section, name, tolerance, pastEnds = past)
                    val onward = CarriedCut(on, emptySet(), ball, name, tolerance, Mode.ONWARD, grown = grown)
                    if (outcomeOf { onward.endsStanding() }.orNull() == true) return null
                    val cut = onward.result(on)
                    (grown?.named(cut) ?: cut).withoutCutOff(body, name)
                }.orNull()?.takeIf { it.standsGone(body, edge, name, asked) }
            }

            /** Where the ball leaves one of its faces smoothly for the next, it rolls on over that one of [on]. */
            private fun overHops(on: Body, past: Double): Body? {
                val hops = on.hopsFromEnds(edge, section.radius, name, tolerance)
                val balls = outcomeOf {
                    stretches(on, edge, hops).map { (piece, uses) ->
                        RollingBall(piece, uses, section, name, tolerance, pastEnds = past)
                    }
                }.orNull() ?: return null
                val joints = balls.drop(1).mapTo(LinkedHashSet()) { it.edge.startVertex }
                val rolled = { further: Double -> balls.map { CarriedCut(on, joints, it, name, tolerance, Mode.ONWARD, further) } }
                val standing = { further: Double -> outcomeOf { rolled(further).any(CarriedCut::endsStanding) }.orNull() == true }
                val cut = { further: Double ->
                    stillWanted()
                    outcomeOf { foldPieces(on, rolled(further)).withoutCutOff(body, name) }.orNull()
                }
                val rounds = outcomeOf { rolled(0.0).map { it.restRound } }.orNull()?.filter { it > 0.0 }
                if (rounds == null || (hops.isEmpty() && rounds.isEmpty())) return null
                // Twice as far each time round the closed paths while an end is seen to stand and the two ends of each lie apart. One
                // cut is made, at the first length none is seen to: further on the wedge meets no more of the part's walls.
                val round = rounds.minOrNull() ?: 0.0
                val once = section.radius * 2
                return generateSequence(once) { it * 2 }.takeWhile { it == once || it * 2 < round }
                    .firstOrNull { !standing(it) }?.let(cut)?.takeIf(::standsAlone)
            }

            private fun standsAlone(made: Body): Boolean = made.standsGone(body, edge, name, asked) &&
                made.keepsRunsPast(body, edge, section.radius, tolerance) && !made.creasedAnew(body)
        }

        /** Whether this, [edge] of [body] filleted as [name], shows nothing of its cutter, keeps the edge's other pieces and is sound. */
        private fun Body.standsGone(body: Body, edge: Edge, name: String, asked: Tolerance): Boolean =
            !showsCutter(body, name) && keepsOtherPieces(body, listOf(edge), asked) && strictOk(body, this, asked.heldOn(body))

        /** Whether this, a fillet of [edge] of [body], left each edge that one runs on into smoothly further past its ends than [reach]. */
        private fun Body.keepsRunsPast(body: Body, edge: Edge, reach: Double, tolerance: Tolerance): Boolean {
            val ends = listOf(edge.startVertex.position, edge.endVertex.position)
            return tangentChains(body, listOf(edge), { true }, smoothWithin(reach, tolerance)).filter { next ->
                next !== edge && listOf(next.startVertex, next.endVertex).any { far -> ends.all { it.distanceTo(far.position) > reach } }
            }.all { next ->
                body.facesOn(next).flatMap { facesAnswering(it.name) }.flatMap { it.edges }
                    .any { it.distanceTo(next.midpoint) <= tolerance.linear }
            }
        }

        /** Whether two faces of this meet at a crease that met at no edge of [body]: a crease that only runs on is none. */
        private fun Body.creasedAnew(body: Body): Boolean = creasesSince(body).any { crease ->
            val (one, other) = facesOn(crease).map { face -> (face.origins + face.name).flatMapTo(LinkedHashSet(), body::facesAnswering) }
            one.none { face -> face.edges.any { edge -> body.facesOn(edge).any { it !== face && it in other } } }
        }

        /** [edge] parted where its ball crosses onto the next face ([hops]), with the faces the ball rolls on along each piece. */
        private fun stretches(body: Body, edge: Edge, hops: List<Hop>): List<Pair<Edge, List<Pair<Face, Coedge>>>> {
            val uses = body.facesOn(edge).map { face -> face to face.loops.flatMap(Loop::coedges).first { it.edge === edge } }
            val cuts = hops.mapNotNull { it.crossing?.from }.distinct().sorted()
            val inner = cuts.map { it to Vertex(edge.curve.point(it)) }
            return (listOf(edge.start to edge.startVertex) + inner + (edge.end to edge.endVertex)).zipWithNext { (from, start), (to, end) ->
                val piece = if (cuts.isEmpty()) edge else Edge(edge.curve, from, to, start, end)
                val onto = hops.filter { it.rollsAt(piece.midpoint) }.associate { it.left to it.onto }
                piece to uses.map { (face, use) -> (onto[face] ?: face) to use }
            }
        }

        private fun buildPiece(ask: CutAsk, edge: Edge, mode: Mode, drawn: Curve?, reach: Double): CarriedCut {
            val uses = rolledOn(ask, edge).map { (face, use) ->
                (if (drawn != null && !runsInto(ask.body, use.face, edge)) runOn(face, reach, ask.tolerance) else face) to use.coedge
            }
            return CarriedCut(
                ask.body,
                ask.joints,
                RollingBall(edge, uses, ask.section, ask.name, ask.tolerance, drawn, turningOn(ask, edge, uses)),
                ask.name,
                ask.tolerance,
                mode,
                memo = ask.memo,
            )
        }

        /** The far edge each of [uses]' faces has where the ball of [edge] turns on it ([OverValley]), by the face it is rolled as. */
        private fun turningOn(ask: CutAsk, edge: Edge, uses: List<Pair<Face, Coedge>>): Map<Face, Edge> = uses.mapNotNull { (face, use) ->
            ask.over.turns.firstOrNull { it.edge === edge && it.over.loops.any { loop -> use in loop.coedges } }?.let { face to it.on }
        }.toMap()

        private class Use(val face: Face, val coedge: Coedge)

        /** The face the ball of [edge] rolls on at each of its two uses: the edge's own, or the next where it hops. */
        private fun rolledOn(ask: CutAsk, edge: Edge): List<Pair<Face, Use>> = ask.body.facesOn(edge).map { face ->
            val onto = ask.over.hops.firstOrNull { it.edge === edge && it.left === face }?.onto ?: face
            onto to Use(face, face.loops.flatMap(Loop::coedges).first { it.edge === edge })
        }

        private fun ofAnalytic(ask: CutAsk, uncurved: List<CarriedCut>, curvedReady: List<CarriedCut>?): Body? {
            curvedReady?.let { pieces -> outcomeOf { made(ask.body, pieces, ask.tolerance) }.orNull()?.let { return it } }
            stillWanted()
            return outcomeOf { made(ask.body, uncurved, ask.tolerance) }.orNull()
        }

        private class SplineOutcome(val built: Body?, val relaxed: Body?, val failure: Outcome.Failed?)

        private fun ofPipe(
            ask: CutAsk,
            uncurved: List<CarriedCut>,
            curvedReady: List<CarriedCut>?,
            runsOut: Boolean,
            reach: Double,
        ): Body? {
            val hasBSpline = uncurved.any { it.ball.first.surface is BSplineSurface || it.ball.second.surface is BSplineSurface }
            val ready = curvedReady?.takeUnless { hasBSpline && it.any { p -> p.clampsAtEnd() } }
            val (curvedStrict, curvedRelaxed) = tryCurvedFirst(ask, ready, runsOut, hasBSpline)
            if (curvedStrict != null || (ask.over.trimmed && ready != null)) return curvedStrict
            val clamped = hasBSpline && !ask.over.trimmed && curvedRelaxed == null && uncurved.any { it.clampsAtEnd() }
            val extended = lazy { extendedBalls(ask, uncurved, curvedReady, reach) }
            val earlyExtended = if (clamped) tryExtendedPipe(ask, extended.value, Mode.SPLINE) else null
            return earlyExtended ?: unextendedSpline(ask, uncurved, curvedRelaxed, extended, skipExtendedSpline = clamped)
        }

        private fun unextendedSpline(
            ask: CutAsk,
            uncurved: List<CarriedCut>,
            curvedRelaxed: Body?,
            extended: Lazy<List<RollingBall>?>,
            skipExtendedSpline: Boolean,
        ): Body? {
            val splinePieces = uncurved.map {
                CarriedCut(ask.body, ask.joints, it.ball, ask.name, ask.tolerance, Mode.SPLINE, memo = ask.memo)
            }
            val splineOut = outcomeOf { foldPieces(ask.body, splinePieces) }.also { stillWanted() }
            val splineBuilt = (splineOut as? Outcome.Done)?.value
            val strict = splineBuilt?.takeIf { strictOk(ask.body, it, ask.tolerance) }
            if (ask.over.trimmed) return strict
            return strict ?: run {
                val splineRelaxed = splineBuilt?.takeIf {
                    relaxedOk(ask.body, it, ask.tolerance) && uncurved.all { p -> p.withinBox(ask.body, it) }
                }
                fallbackPipe(
                    ask,
                    uncurved,
                    SplineOutcome(splineBuilt, splineRelaxed ?: curvedRelaxed, splineOut as? Outcome.Failed),
                    extended,
                    skipExtendedSpline = skipExtendedSpline,
                )
            }
        }

        private fun tryCurvedFirst(
            ask: CutAsk,
            curvedReady: List<CarriedCut>?,
            runsOut: Boolean,
            hasBSpline: Boolean,
        ): Pair<Body?, Body?> = when {
            runsOut && curvedReady != null -> tryCurvedPipe(ask, curvedReady)
            !hasBSpline && curvedReady != null -> tryCurvedSpline(ask, curvedReady) to null
            else -> null to null
        }

        private fun tryCurvedPipe(ask: CutAsk, curvedReady: List<CarriedCut>): Pair<Body?, Body?> {
            val out = outcomeOf { foldPieces(ask.body, curvedReady) }.also { stillWanted() }
            val built = (out as? Outcome.Done)?.value ?: return null to null
            if (strictOk(ask.body, built, ask.tolerance)) return built to null
            val relaxed = built.takeIf { relaxedOk(ask.body, it, ask.tolerance) && curvedReady.all { p -> p.withinBox(ask.body, it) } }
            return null to relaxed
        }

        private fun tryCurvedSpline(ask: CutAsk, curvedReady: List<CarriedCut>): Body? {
            val splineCurved = curvedReady.map {
                CarriedCut(ask.body, ask.joints, it.ball, ask.name, ask.tolerance, Mode.CURVED_SPLINE, memo = ask.memo)
            }
            val out = outcomeOf { foldPieces(ask.body, splineCurved) }.also { stillWanted() }
            return (out as? Outcome.Done)?.value?.takeIf { strictOk(ask.body, it, ask.tolerance) }
        }

        private fun fallbackPipe(
            ask: CutAsk,
            uncurved: List<CarriedCut>,
            spline: SplineOutcome,
            extended: Lazy<List<RollingBall>?>,
            skipExtendedSpline: Boolean = false,
        ): Body? = (if (skipExtendedSpline) null else tryExtendedSpline(ask, uncurved, spline, extended))
            ?: tryPlainFallback(ask, uncurved, spline, extended)
            ?: tryTuckedConcave(ask, uncurved)

        private fun tryExtendedSpline(
            ask: CutAsk,
            uncurved: List<CarriedCut>,
            spline: SplineOutcome,
            extended: Lazy<List<RollingBall>?>,
        ): Body? {
            val hasBSpline = uncurved.any { it.ball.first.surface is BSplineSurface || it.ball.second.surface is BSplineSurface }
            return if (hasBSpline && spline.relaxed == null && uncurved.any { it.clampsAtEnd() }) {
                tryExtendedPipe(ask, extended.value, Mode.SPLINE)
            } else {
                null
            }
        }

        private fun tryPlainFallback(
            ask: CutAsk,
            uncurved: List<CarriedCut>,
            spline: SplineOutcome,
            extended: Lazy<List<RollingBall>?>,
        ): Body? {
            val hasBSpline = uncurved.any { it.ball.first.surface is BSplineSurface || it.ball.second.surface is BSplineSurface }
            val bothBSpline = uncurved.any { it.ball.first.surface is BSplineSurface && it.ball.second.surface is BSplineSurface }
            val tryPlain = !hasBSpline ||
                spline.built != null ||
                (!bothBSpline && spline.failure != null && failedOnSupportTangency(spline.failure, uncurved))
            val plain = if (tryPlain) tryPlainPipe(ask, uncurved, spline.relaxed) else spline.relaxed
            return if (plain != null || !hasBSpline) plain else tryExtendedPipe(ask, extended.value, Mode.PLAIN)
        }

        private fun tryTuckedConcave(ask: CutAsk, uncurved: List<CarriedCut>): Body? {
            val single = uncurved.singleOrNull() ?: return null
            return TuckedConcaveWedge(ask.body, single.ball, ask.name, single.blendName, ask.tolerance).build()
        }

        private fun extendedBalls(
            ask: CutAsk,
            uncurved: List<CarriedCut>,
            curvedReady: List<CarriedCut>?,
            reach: Double,
        ): List<RollingBall>? {
            stillWanted()
            val grown = uncurved.mapIndexed { index, piece ->
                val original = rolledOn(ask, piece.edge)
                val ready = reusableExtendedBall(ask, piece, curvedReady?.getOrNull(index), original)
                if (ready != null) {
                    val readyFaces = setOf(ready.first, ready.second)
                    Triple(piece, ready to null, original.any { (was, _) -> was !in readyFaces })
                } else {
                    val uses = original.map { (face, use) -> runOn(face, reach, ask.tolerance) to use.coedge }
                    Triple(piece, null to uses, original.zip(uses).any { (was, now) -> now.first !== was.first })
                }
            }
            if (grown.none { it.third }) return null
            return outcomeOf {
                grown.map { (piece, built, _) ->
                    val (ready, uses) = built
                    ready ?: checkNotNull(uses).let {
                        RollingBall(piece.edge, it, ask.section, ask.name, ask.tolerance, piece.path, turningOn(ask, piece.edge, it))
                    }
                }
            }.orNull()
        }

        private fun reusableExtendedBall(
            ask: CutAsk,
            piece: CarriedCut,
            readyPiece: CarriedCut?,
            original: List<Pair<Face, Use>>,
        ): RollingBall? {
            if (readyPiece == null || readyPiece.ball === piece.ball || readyPiece.edge !== piece.edge) return null
            val blocked = original.any { (face, use) -> face.surface is BSplineSurface && runsInto(ask.body, use.face, piece.edge) }
            return if (blocked) null else readyPiece.ball
        }

        private fun tryExtendedPipe(ask: CutAsk, balls: List<RollingBall>?, mode: Mode): Body? {
            val ready = balls ?: return null
            stillWanted()
            val pieces = ready.map { ball -> CarriedCut(ask.body, ask.joints, ball, ask.name, ask.tolerance, mode, memo = ask.memo) }
            return tryPlainPipe(ask, pieces, null)
        }

        private fun tryPlainPipe(ask: CutAsk, uncurved: List<CarriedCut>, relaxed: Body?): Body? {
            val plainBuilt = outcomeOf { foldPieces(ask.body, uncurved) }.orNull()
            return when {
                plainBuilt != null && strictOk(ask.body, plainBuilt, ask.tolerance) -> plainBuilt
                relaxed != null -> relaxed
                plainBuilt != null && relaxedOk(ask.body, plainBuilt, ask.tolerance) &&
                    uncurved.all { p -> p.withinBox(ask.body, plainBuilt) } -> plainBuilt
                else -> null
            }
        }

        private fun foldPieces(body: Body, pieces: List<CarriedCut>): Body = pieces.fold(body) { cut, piece -> piece.result(cut, pieces) }

        private fun strictOk(body: Body, built: Body, tolerance: Tolerance): Boolean = BodyCheck.wholeSince(built, listOf(body), tolerance)

        private fun relaxedOk(body: Body, built: Body, tolerance: Tolerance): Boolean {
            val meet = tolerance.meeting(body)
            return meet.linear > tolerance.linear &&
                BodyCheck.wholeSince(built, listOf(body), meet) &&
                !hasNewShallowAngle(body, built)
        }

        internal fun hasNewShallowAngle(before: Body, after: Body): Boolean {
            val lowDeg = 0.5
            val highDeg = 10.0
            val halfTurn = 180.0
            val minCos = cos(highDeg * PI / halfTurn)
            val maxCos = cos(lowDeg * PI / halfTurn)
            val added = after.descent?.takeIf { it.from === before.answers }?.added
                ?: after.faces.filter { before.faceNamed(it.name) == null }
            return added.any { face ->
                face.edges.any { e ->
                    if (e in before.usesOf) return@any false
                    val pair = after.facesOn(e)
                    if (pair.size != 2) return@any false
                    val at = e.midpoint
                    val dot = (pair[0].normalAt(at) dot pair[1].normalAt(at)).coerceIn(-1.0, 1.0)
                    dot > minCos && dot < maxCos
                }
            }
        }

        private fun failedOnSupportTangency(failed: Outcome.Failed, pieces: List<CarriedCut>): Boolean {
            if (!failed.failure.message.contains("too intricate a curve")) return false
            val supportNames = pieces.flatMapTo(LinkedHashSet()) { listOf(it.ball.first.name, it.ball.second.name) }
            return failed.failure.faces.any { it in supportNames }
        }

        private fun activeEdges(body: Body, edges: List<Edge>, section: Section): List<Edge>? {
            if (edges.isEmpty()) return null
            if (tangentChains(body, edges.take(1)).containsAll(edges) || body.mitresOf(edges).isNotEmpty()) return edges
            val sliverShare = 0.05
            // Edges between the same pair of faces where a tiny sliver meets a long edge at a slight kink: carry the main edge over it.
            val samePair = edges.map { body.facesOn(it).mapTo(LinkedHashSet()) { f -> f.name } }.distinct().singleOrNull()
                ?.takeIf { it.size == 2 } != null
            val radius = (section as? Section.Round)?.radius ?: 0.0
            if (!samePair || radius <= 0.0) return null
            val major = edges.filter { e -> e.startVertex.position.distanceTo(e.endVertex.position) > radius * sliverShare || e.isClosed }
            val minor = edges - major.toSet()
            val majorVerts = major.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
            return major.takeIf { it.isNotEmpty() && minor.all { m -> m.startVertex in majorVerts || m.endVertex in majorVerts } }
        }

        private fun made(body: Body, pieces: List<CarriedCut>, tolerance: Tolerance): Body? =
            foldPieces(body, pieces).takeIf { strictOk(body, it, tolerance) }

        // Past an end of [edge], a face that meets another B-spline face there would run on along that face at a shallow angle.
        private fun runsInto(body: Body, face: Face, edge: Edge): Boolean = face.edges.filter { it !== edge }.any { side ->
            listOf(edge.startVertex, edge.endVertex).any { it === side.startVertex || it === side.endVertex } &&
                body.facesOn(side).any { other -> other !== face && other.surface is BSplineSurface }
        }

        // [face] where it lies on a B-spline, that surface run on past its borders by [reach], the face where it was.
        private fun runOn(face: Face, reach: Double, tolerance: Tolerance): Face {
            val surface = face.surface as? BSplineSurface ?: return face
            val on = surface.runOnPastBorders(reach, tolerance)
            return if (on === surface) face else Face(on, face.forward, face.loops, face.name, face.origins)
        }
    }
}
