package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.runOnReach
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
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
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.heldOn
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
) {
    internal enum class Mode(val curvedCarry: Boolean, val useSpline: Boolean) {
        PLAIN(false, false),
        CURVED(true, false),
        SPLINE(false, true),
        CURVED_SPLINE(true, true),

        /** Carried on as far as the path goes, however much further than the ball it takes of the solid past an end ([goneOn]). */
        ONWARD(true, false),
    }

    private val curvedCarry: Boolean get() = mode.curvedCarry
    private val useSpline: Boolean get() = mode.useSpline
    private val edge = ball.edge

    // The faces the ball rolls on, and the edge's own where it passes over one whole onto the next.
    private val own = (listOf(ball.first, ball.second) + body.facesOn(edge)).mapTo(LinkedHashSet()) { it.name }
    private val size = ball.size
    val path = ball.path
    private val convex = ball.convex
    private val blendName = FaceName(listOf(ball.first.name.value, ball.second.name.value).sorted().joinToString("|", "$name[", "]"))
    private val wedgeBuilder by lazy { CarriedPipeWedge(ball, name, blendName, tolerance, useSpline) }

    private val quarter = 0.25
    private val half = 0.5
    private val two = 2.0
    private val three = 3.0
    private val four = 4.0
    private val gapShare = 0.4
    private val shallowLowRad = 0.5 * PI / 180.0
    private val shallowHighRad = 10.0 * PI / 180.0

    private fun speed(at: Double): Double = path.derivative(at).length

    /** The path's parameters at the edge's two ends, in order, the edge's middle between them. */
    private fun span(): Pair<Double, Double> {
        val (startAt, endAt) = path.parameter(edge.startVertex.position) to path.parameter(edge.endVertex.position)
        val period = path.period ?: return minOf(startAt, endAt) to maxOf(startAt, endAt)
        if (edge.isClosed) return startAt to startAt + period
        val ahead = (path.parameter(edge.midpoint) - startAt).mod(period) <= (endAt - startAt).mod(period)
        return if (ahead) startAt to startAt + (endAt - startAt).mod(period) else endAt to endAt + (startAt - endAt).mod(period)
    }

    private fun clampsAtEnd(): Boolean {
        val (from, to) = span()
        return listOf(ball.first.surface, ball.second.surface).any { s ->
            s is BSplineSurface && (s.beyond(path.point(from)) > tolerance.linear || s.beyond(path.point(to)) > tolerance.linear)
        }
    }

    private fun endAt(at: Double): Vertex {
        val there = path.point(at)
        return listOf(edge.startVertex, edge.endVertex).minBy { it.position.distanceTo(there) }
    }

    /**
     * How far, in the path's parameter, the wedge can be carried past one end along [way]: to where a line leaves the
     * solid's box, half the [rest] of a closed path, no further along any other.
     */
    private fun room(at: Double, way: Double, rest: Double?): Double = when {
        path is Line && edge.curve is Line -> {
            val from = path.point(at)
            val heading = path.derivative(at) * way
            val corners = body.bounds.let { (minB, maxB) ->
                listOf(minB.x, maxB.x).flatMap { x ->
                    listOf(minB.y, maxB.y).flatMap { y -> listOf(minB.z, maxB.z).map { z -> Vec3(x, y, z) } }
                }
            }
            (corners.maxOf { (it - from) dot heading.normalized() }.coerceAtLeast(0.0) + size) / heading.length
        }
        rest != null && edge.curve.period != null ->
            if (ending.isNotEmpty()) rest / two else periodicCarry(at, rest)
        mode == Mode.ONWARD && path is IntersectionCurve && path.period == null -> goingOver(path.knots, at, way)
        curvedCarry && path is Parabola -> speed(at).takeIf { it > tolerance.linear }?.let { size * four / it } ?: 0.0
        curvedCarry && path is IntersectionCurve && path.period == null -> clearOf(path.knots, at, way)
        else -> 0.0
    }

    /**
     * How far past [at] the path goes at all, or, beside a face that ends at its borders, its own radius if that is less:
     * past them such a face is known by its last span alone, and is followed no further than the ball needs to clear the end.
     */
    private fun goingOver(knots: List<Double>, at: Double, way: Double): Double {
        val left = if (way > 0) knots.last() - at else at - knots.first()
        val bordered = listOf(ball.first, ball.second).any { it.surface.hasBorder }
        return if (bordered) min(left, size / speed(at)) else left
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

    /** The flat faces that end the wedge: the [walls] but, carried along a curved path, those it rolls by. */
    private val ending: List<Face> by lazy { walls.filterNot { curvedCarry && alongside(it) } }

    /**
     * The faces beside either of the wedge's two faces across an inside corner (filling, an outside one), which stand
     * in the ball's way, the whole edge lying to one side of each: the flat ones, and the round ones of an edge that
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
            val ahead = { p: Vec3 -> (wall.surface.signedDistance(p) * (if (wall.forward) 1.0 else -1.0)) * (if (convex) 1.0 else -1.0) }
            listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position)
                .all { if (corner != null) !corner.holdsBack(it, tolerance) else ahead(it) >= -tolerance.linear }
        }
        val (sinks, others) = standing.partition { it.surface is Cone }
        val round = roundWalled(others)
        others.filter { it.surface is Plane || round } + countersinks(sinks)
    }

    private fun standsWhole(surface: Surface): Boolean = surface is Plane || surface is Cylinder || surface is Cone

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
     * from behind would take what lies along it there.
     */
    private fun roundWalled(standing: List<Face>): Boolean = mode == Mode.PLAIN &&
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

    /** [tool] less what of it lies past each of the [ending] faces' surfaces; one they leave nothing of is refused. */
    private fun ended(tool: Body): Body = ending.fold(tool) { left, wall ->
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
        Booleans.union(on, tool, tolerance).orFail() to Booleans.subtract(tool, on, tolerance).orFail().shells.map { Body(it) }
    }

    private fun aside(): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a blend past pieces of the body that lie side by side along its edge is not built yet",
        listOf(edge.midpoint),
        listOf(ball.first.name, ball.second.name),
    )

    private class Tried(val made: Body, val pastLow: Boolean, val pastHigh: Boolean, val isolated: Boolean)

    private class AttemptLog {
        val seen = LinkedHashSet<Triple<Double, Double, Boolean>>()
        var firstFailed: Outcome.Failed? = null
    }

    private fun tryRun(on: Body, log: AttemptLog, stopLow: Boolean, stopHigh: Boolean): Outcome<Tried>? {
        stillWanted()
        val c = carry(stopLow, stopHigh)
        if (!log.seen.add(Triple(c.low, c.high, wholeRim(c)))) return null
        val out = outcomeOf { tried(on, stopLow, stopHigh) }
        if (out is Outcome.Failed && log.firstFailed == null) log.firstFailed = out
        return out
    }

    private fun cleanResult(out: Outcome<Tried>?): Body? = (out as? Outcome.Done)?.value?.takeIf { !it.pastLow && !it.pastHigh }?.made

    /**
     * [on] with the edge filleted. The wedge is carried on past each free end; where the lump it then takes reaches
     * further past that end than the ball's own radius, it has run on into the volume there, and the cut is made again
     * with the wedge stopped at that end.
     */
    fun result(on: Body): Body {
        stillWanted()
        if (!ball.turns) CarriedRevolvedRing(ball, blendName, tolerance).build(on)?.let { return it }
        val log = AttemptLog()
        if (!convex) {
            tryConcaveStopped(on, log)?.let { return it }
        }
        val firstTry = tryRun(on, log, stopLow = false, stopHigh = false)
        val picked = resolveCarried(on, log, firstTry)
            ?: stoppedLeast(on, log)
            ?: (firstTry as? Outcome.Done)?.value?.takeIf { it.isolated }?.made
        return picked ?: run {
            if (firstTry is Outcome.Done) aside()
            log.firstFailed?.orFail()
            aside()
        }
    }

    private fun tryConcaveStopped(on: Body, log: AttemptLog): Body? {
        val stopped = cleanResult(tryRun(on, log, stopLow = true, stopHigh = true)) ?: return null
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
        val raw = when {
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
        val freeLow = endAt(from) !in joints && (edge.isClosed || !stopLow)
        val freeHigh = endAt(to) !in joints && (edge.isClosed || !stopHigh)
        return Carry(from, to, endPast(from, -1.0, freeLow, rest), endPast(to, 1.0, freeHigh, rest), freeLow, freeHigh)
    }

    private fun wholeRim(carry: Carry): Boolean =
        path.period != null && (edge.isClosed || (carry.freeLow && carry.freeHigh && ending.isNotEmpty() && edge.curve.period != null))

    private fun tried(on: Body, stopLow: Boolean, stopHigh: Boolean): Tried {
        val carry = carry(stopLow, stopHigh)
        val whole = wholeRim(carry)
        val tool = ended(if (whole) wedgeBuilder.ring() else wedgeBuilder.wedge(carry.low, carry.high))
        val (made, lumps) = cut(on, tool)
        val mine = lumps.filter(::holdsEdge)
        if (mine.isEmpty() && lumps.isNotEmpty()) aside()
        val ends = reached(mine, (carry.from + carry.to) * half)
        val (pastLow, pastHigh) = pastFlags(carry, ends, whole)
        val allMine = mine.size == lumps.size
        val done = if (allMine || pastLow || pastHigh) made else resolveExtraLumps(on, tool, mine to lumps, carry to ends, whole)
        return Tried(done, pastLow, pastHigh, allMine || (!pastLow && !pastHigh))
    }

    private fun pastFlags(carry: Carry, ends: List<Double>, whole: Boolean): Pair<Boolean, Boolean> {
        if (mode == Mode.ONWARD) return false to false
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

    private fun again(on: Body, ends: List<Double>, carried: ClosedFloatingPointRange<Double>, whole: Boolean): Body {
        val margin = { at: Double -> size / speed(at) }
        val (lowest, highest) = ends.min().let { it - margin(it) } to ends.max().let { it + margin(it) }
        val (start, end) = if (whole) lowest to highest else maxOf(carried.start, lowest) to minOf(carried.endInclusive, highest)
        if (path.period?.let { end - start >= it } == true) aside()
        val (made, lumps) = cut(on, ended(wedgeBuilder.wedge(start, end)))
        if (!lumps.all(::holdsEdge)) aside()
        return made
    }

    companion object {
        /** What a wedge's own sides and ends are called after its blend. */
        private val WEDGE_FACES = listOf(".first", ".second", ".low", ".high")

        private class CutAsk(
            val body: Body,
            val joints: Set<Vertex>,
            val section: Section,
            val name: String,
            val tolerance: Tolerance,
            val over: Passed,
        )

        /**
         * Where balls pass over a face whole: turning on its far edge ([turns]), or rolling on the face next to it ([hops]);
         * and whether to make only what the part's walls end ([trimmed]).
         */
        private class Passed(val turns: List<OverValley>, val hops: List<Hop>, val trimmed: Boolean)

        /**
         * [body] with [edges] filleted: one edge, or a run of edges each running on into the next smoothly, the ball rolling
         * on over them, one wedge to each edge, the wedges meeting square to the path where the edges join. Null where the
         * edges are no such run, or where the solid so made is not sound. Each ball rolls between its edge's two faces,
         * or, where it passes over one of them whole, on that one's far edge ([turns]) or, where that one runs smoothly
         * into the next face, on the next face ([hops]). With [trimmed], only what the part's own walls can end is made,
         * and in one way: a wedge no wall ends keeps its flat ends however it is made.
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
        ): Body? {
            val tolerance = asked.over(body)
            val active = activeEdges(body, edges, section)?.takeUnless { list ->
                list.any { e -> body.facesOn(e).let { it.size == 2 && smoothAlong(e, it[0], it[1], tolerance) } }
            } ?: return null
            stillWanted()
            val ends = active.filterNot(Edge::isClosed).flatMap { listOf(it.startVertex, it.endVertex) }
            val joints = ends.filterTo(LinkedHashSet()) { vertex -> ends.count { it === vertex } > 1 }
            val ask = CutAsk(body, joints, section, name, tolerance, Passed(turns, hops, trimmed))
            val reach = body.runOnReach((section as? Section.Round)?.radius ?: 0.0)
            val plain = outcomeOf { active.map { buildPiece(ask, it, Mode.CURVED, null, reach) } }.orNull()
            val runsOut = plain?.any { it.runsOut } == true
            val curvedReady = plain?.let { pieces ->
                outcomeOf {
                    active.zip(pieces).map { (e, cut) -> if (cut.runsOut) buildPiece(ask, e, Mode.CURVED, cut.path, reach) else cut }
                }.orNull()
            }?.takeIf { pieces -> pieces.any { it.carries } }
            val uncurved = plain?.map { CarriedCut(body, joints, it.ball, name, tolerance, Mode.PLAIN) }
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
        fun goneOn(body: Body, edge: Edge, section: Section.Round, name: String, asked: Tolerance): Body? {
            if (edge.isClosed || body.facesOn(edge).size != 2) return null
            val past = if (body.facesOn(edge).any { it.surface.hasBorder }) section.radius else body.bounds.size.length
            // A round run on so far that its weights fall to nothing is no surface: that fails, and it is not followed.
            val on = outcomeOf { body.roundsRunOn(edge, past) }.orNull() ?: return null
            val uses = on.facesOn(edge).map { face -> face to face.loops.flatMap(Loop::coedges).first { it.edge === edge } }
            val tolerance = asked.over(body)
            stillWanted()
            return outcomeOf {
                val ball = RollingBall(edge, uses, section, name, tolerance, pastEnds = past)
                CarriedCut(on, emptySet(), ball, name, tolerance, Mode.ONWARD).result(on).withoutCutOff(body, name)
            }.orNull()?.takeIf {
                !it.showsCutter(body, name) && it.keepsOtherPieces(body, listOf(edge), asked) && strictOk(body, it, asked.heldOn(body))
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
            val splinePieces = uncurved.map { CarriedCut(ask.body, ask.joints, it.ball, ask.name, ask.tolerance, Mode.SPLINE) }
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
                    reach,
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
            val splineCurved = curvedReady.map { CarriedCut(ask.body, ask.joints, it.ball, ask.name, ask.tolerance, Mode.CURVED_SPLINE) }
            val out = outcomeOf { foldPieces(ask.body, splineCurved) }.also { stillWanted() }
            return (out as? Outcome.Done)?.value?.takeIf { strictOk(ask.body, it, ask.tolerance) }
        }

        private fun fallbackPipe(ask: CutAsk, uncurved: List<CarriedCut>, spline: SplineOutcome, reach: Double): Body? =
            tryExtendedSpline(ask, uncurved, spline, reach)
                ?: tryPlainFallback(ask, uncurved, spline, reach)
                ?: tryTuckedConcave(ask, uncurved)

        private fun tryExtendedSpline(ask: CutAsk, uncurved: List<CarriedCut>, spline: SplineOutcome, reach: Double): Body? {
            val hasBSpline = uncurved.any { it.ball.first.surface is BSplineSurface || it.ball.second.surface is BSplineSurface }
            return if (hasBSpline && spline.relaxed == null && uncurved.any { it.clampsAtEnd() }) {
                tryExtendedPipe(ask, uncurved, reach, Mode.SPLINE)
            } else {
                null
            }
        }

        private fun tryPlainFallback(ask: CutAsk, uncurved: List<CarriedCut>, spline: SplineOutcome, reach: Double): Body? {
            val hasBSpline = uncurved.any { it.ball.first.surface is BSplineSurface || it.ball.second.surface is BSplineSurface }
            val bothBSpline = uncurved.any { it.ball.first.surface is BSplineSurface && it.ball.second.surface is BSplineSurface }
            val tryPlain = !hasBSpline ||
                spline.built != null ||
                (!bothBSpline && spline.failure != null && failedOnSupportTangency(spline.failure, uncurved))
            val plain = if (tryPlain) tryPlainPipe(ask, uncurved, spline.relaxed) else spline.relaxed
            return if (plain != null || !hasBSpline) plain else tryExtendedPipe(ask, uncurved, reach, Mode.PLAIN)
        }

        private fun tryTuckedConcave(ask: CutAsk, uncurved: List<CarriedCut>): Body? {
            val single = uncurved.singleOrNull() ?: return null
            return TuckedConcaveWedge(ask.body, single.ball, ask.name, single.blendName, ask.tolerance).build()
        }

        private fun tryExtendedPipe(ask: CutAsk, uncurved: List<CarriedCut>, reach: Double, mode: Mode): Body? {
            stillWanted()
            val pieces = outcomeOf {
                uncurved.map { piece ->
                    val uses = rolledOn(ask, piece.edge).map { (face, use) -> runOn(face, reach, ask.tolerance) to use.coedge }
                    val turning = turningOn(ask, piece.edge, uses)
                    val ball = RollingBall(piece.edge, uses, ask.section, ask.name, ask.tolerance, piece.path, turning)
                    CarriedCut(ask.body, ask.joints, ball, ask.name, ask.tolerance, mode)
                }
            }.orNull() ?: return null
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

        private fun foldPieces(body: Body, pieces: List<CarriedCut>): Body = pieces.fold(body) { cut, piece -> piece.result(cut) }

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
            if (tangentChains(body, edges.take(1)).containsAll(edges)) return edges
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
