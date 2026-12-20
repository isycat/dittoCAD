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
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Parabola
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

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
    }

    private val curvedCarry: Boolean get() = mode.curvedCarry
    private val useSpline: Boolean get() = mode.useSpline
    private val own = setOf(ball.first.name, ball.second.name)

    private val edge = ball.edge
    private val size = ball.size
    val path = ball.path
    private val convex = ball.convex
    private val blendName = FaceName(listOf(ball.first.name.value, ball.second.name.value).sorted().joinToString("|", "$name[", "]"))

    private fun footOn(surface: Surface, centre: Vec3): Vec3 = surface.point(surface.parameters(centre))

    private fun speed(at: Double): Double = path.derivative(at).length

    /** One section of the wedge, where the ball's centre is at [at] of its path. */
    private inner class Cut(val at: Double) {
        val centre = path.point(at)
        val along = path.derivative(at).normalized()
        val onFirst = Vertex(footOn(ball.first.surface, centre))
        val onSecond = Vertex(footOn(ball.second.surface, centre))
        val apex = Vertex(apexOf(centre, along, onFirst.position, onSecond.position))
        val capOrigin: Vec3
        val capAxis: Vec3

        init {
            val offA = abs((onFirst.position - centre) dot along)
            val offB = abs((onSecond.position - centre) dot along)
            val planeLimit = tolerance.linear * 0.25
            val minAlign = 0.25
            if (max(offA, offB) <= planeLimit) {
                capOrigin = centre
                capAxis = along
            } else {
                val rawN = (onSecond.position - onFirst.position) cross (apex.position - onFirst.position)
                val n = rawN.takeIf { it.length > tolerance.linear * tolerance.linear }?.normalized()
                val oriented = n?.let { if ((it dot along) >= 0.0) it else -it }
                if (oriented != null && (oriented dot along) > minAlign) {
                    capOrigin = onFirst.position
                    capAxis = oriented
                } else {
                    capOrigin = centre
                    capAxis = along
                }
            }
        }

        val arc: Edge by lazy {
            along(Circle(Frame.fromZ(centre, along, onFirst.position - centre), size), onFirst, onSecond, apex.position)
        }
        val sideFirst: Edge by lazy { across(ball.first.surface, onFirst, centre, along) }
        val sideSecond: Edge by lazy { across(ball.second.surface, onSecond, centre, along) }
        val sideFirstTilted: Edge by lazy { across(ball.first.surface, onFirst, capOrigin, capAxis) }
        val sideSecondTilted: Edge by lazy { across(ball.second.surface, onSecond, capOrigin, capAxis) }

        private fun across(surface: Surface, contact: Vertex, origin: Vec3, axis: Vec3): Edge {
            val middle = (contact.position + apex.position) / 2.0
            return along(sectionOf(surface, Plane(Frame.fromZ(origin, axis)), contact.position, apex.position), contact, apex, middle)
        }

        fun cap(outward: Vec3, tag: String): Face {
            val flat = Plane(Frame.fromZ(centre, outward))
            val inward = apex.position - arc.midpoint
            return Face(flat, true, listOf(loopOf(listOf(arc, sideFirst, sideSecond), flat, true, arc, inward)), FaceName("$name.$tag"))
        }

        fun toPipeEnd(): PipeSectionEnd = PipeSectionEnd(
            centre,
            along,
            onFirst to onSecond,
            capOrigin to capAxis,
            sideFirstTilted to sideSecondTilted,
        )
    }

    /** Where the two faces' surfaces meet in the plane through [centre] square to [along]. */
    private fun apexOf(centre: Vec3, along: Vec3, onFirst: Vec3, onSecond: Vec3): Vec3 {
        val (a, b) = (onFirst - centre) / size to (onSecond - centre) / size
        val start = centre + (a + b) * (size / (1.0 + (a dot b)))
        val surfaces = listOf(ball.first.surface, ball.second.surface)
        val gap = { p: Vec3 -> surfaces.maxOf { abs(it.signedDistance(p)) } }
        val nearer = { p: Vec3 ->
            val gaps = surfaces.map { it.signedDistance(p) } + ((p - centre) dot along)
            val (n1, n2, n3) = surfaces.map { it.normal(it.parameters(p)) } + along
            val det = n1 dot (n2 cross n3)
            val step = ((n2 cross n3) * gaps[0] + (n3 cross n1) * gaps[1] + (n1 cross n2) * gaps[2]) / det
            (p - step).takeIf { abs(det) > tolerance.angular }
        }
        val settled = generateSequence(start) { p -> nearer(p)?.takeIf { gap(it) < gap(p) } }.last()
        return settled.takeIf { gap(it) <= tolerance.linear } ?: fail(
            FailureKind.INVALID_INPUT,
            "the fillet's ball does not fit between ${ball.first.name} and ${ball.second.name} all along the edge",
            listOf(centre),
            listOf(ball.first.name, ball.second.name),
        )
    }

    /**
     * The curve the two faces' surfaces meet in through [from] and [to]: the edge's own where it reaches them, else, the
     * wedge carried past the edge's ends, their meeting followed on out there.
     */
    private fun meetingThrough(from: Double, to: Double, fromPt: Vec3, toPt: Vec3): Curve {
        val off = { curve: Curve, p: Vec3 -> curve.point(curve.parameter(p)).distanceTo(p) }
        if (off(edge.curve, fromPt) + off(edge.curve, toPt) <= tolerance.linear * 2) return edge.curve
        val region = Aabb(fromPt, fromPt).including(toPt).including(edge.midpoint).grown(size)
        val meeting = intersect(ball.first.surface, ball.second.surface, tolerance, region)
        val curves = (meeting as? SurfaceIntersection.Curves)?.curves.orEmpty()
        curves.minByOrNull { off(it, fromPt) + off(it, toPt) }?.takeIf { off(it, fromPt) + off(it, toPt) <= tolerance.linear * 2 }
            ?.let { return it }
        return fittedMeeting(from, to, fromPt, toPt) ?: noSection(fromPt)
    }

    private fun fittedMeeting(from: Double, to: Double, fromPt: Vec3, toPt: Vec3): Curve? {
        val lo = min(from, to)
        val hi = max(from, to)
        val span = hi - lo
        val speedMid = path.derivative((lo + hi) * 0.5).length
        val checkShares = listOf(0.25, 0.5, 0.75)
        val cache = LinkedHashMap<Double, Vec3?>()
        fun evalApex(t: Double): Vec3? = cache.getOrPut(t) {
            stillWanted()
            outcomeOf {
                val c = path.point(t)
                val al = path.derivative(t).normalized()
                apexOf(c, al, footOn(ball.first.surface, c), footOn(ball.second.surface, c))
            }.orNull()
        }
        val valid = span > 0.0 && span * speedMid > tolerance.linear && checkShares.all { evalApex(lo + span * it) != null }
        if (!valid) return null
        val h = span * sqrt(tolerance.linear / max(span * speedMid, 1.0)).coerceIn(1e-6, 1e-3)
        var broken = false
        fun pt(t: Double): Vec3 = when {
            t <= lo -> if (from <= to) fromPt else toPt
            t >= hi -> if (from <= to) toPt else fromPt
            else -> evalApex(t) ?: run {
                broken = true
                fromPt
            }
        }
        fun dv(t: Double): Vec3 {
            val a = max(lo, t - h)
            val b = min(hi, t + h)
            return (pt(b) - pt(a)) / (b - a)
        }
        val curve = hermitesThrough(listOf(::pt to ::dv), lo, hi, tolerance.linear).single()
        val endErr = curve.point(lo).distanceTo(pt(lo)) + curve.point(hi).distanceTo(pt(hi))
        return curve.takeIf { !broken && endErr <= tolerance.linear * 2.0 }
    }

    /** The curve [surface] is cut in by [plane] that passes [from] and [to]. */
    private fun sectionOf(surface: Surface, plane: Plane, from: Vec3, to: Vec3): Curve {
        if (surface is Plane) return Line(from, (to - from).normalized())
        val region = Aabb(from, from).including(to).grown(size)
        val curves = (intersect(surface, plane, tolerance, region) as? SurfaceIntersection.Curves)?.curves.orEmpty()
        val off = { curve: Curve, p: Vec3 -> curve.point(curve.parameter(p)).distanceTo(p) }
        curves.minByOrNull { off(it, from) + off(it, to) }?.takeIf { off(it, from) + off(it, to) <= tolerance.linear * 2 }
            ?.let { return it }
        return fittedSection(surface, plane, from, to) ?: noSection(from)
    }

    private fun projectSectionPoint(surface: Surface, plane: Plane, seed: Vec3): Vec3? {
        val nP = plane.frame.z
        val p0 = plane.frame.origin
        val maxSteps = 8
        var q = seed
        var step = 0
        while (step < maxSteps) {
            val uv = surface.parameters(q)
            val onS = surface.point(uv)
            val nS = surface.normal(uv)
            val f1 = (q - onS) dot nS
            val f2 = (q - p0) dot nP
            if (abs(f1) <= tolerance.linear && abs(f2) <= tolerance.linear) return q
            val d = nS dot nP
            val det = 1.0 - d * d
            if (det <= tolerance.angular * tolerance.angular) return null
            q -= nS * ((f1 - d * f2) / det) + nP * ((f2 - d * f1) / det)
            step++
        }
        val fitMargin = tolerance.linear * 4.0
        val errS = surface.point(surface.parameters(q)).distanceTo(q)
        val errP = abs((q - p0) dot nP)
        return q.takeIf { errS <= fitMargin && errP <= fitMargin }
    }

    private fun fittedSection(surface: Surface, plane: Plane, from: Vec3, to: Vec3): Curve? {
        val chord = to - from
        val len = chord.length
        val checkShares = listOf(0.25, 0.5, 0.75)
        val cache = LinkedHashMap<Double, Vec3?>()
        fun ptAt(s: Double): Vec3? = cache.getOrPut(s) {
            stillWanted()
            when {
                s <= 0.0 -> from
                s >= 1.0 -> to
                else -> projectSectionPoint(surface, plane, from + chord * s)
            }
        }
        if (len <= tolerance.linear || checkShares.any { ptAt(it) == null }) return null
        val h = sqrt(tolerance.linear / max(len, 1.0)).coerceIn(1e-6, 1e-3)
        var broken = false
        fun pt(s: Double): Vec3 = ptAt(s) ?: run {
            broken = true
            from + chord * s
        }
        fun dv(s: Double): Vec3 {
            val a = max(0.0, s - h)
            val b = min(1.0, s + h)
            return (pt(b) - pt(a)) / (b - a)
        }
        val curve = hermitesThrough(listOf(::pt to ::dv), 0.0, 1.0, tolerance.linear).single()
        val endErr = curve.point(0.0).distanceTo(from) + curve.point(1.0).distanceTo(to)
        return curve.takeIf { !broken && endErr <= tolerance.linear * 2.0 }
    }

    private fun noSection(at: Vec3): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a fillet's section does not cross a face in one curve",
        listOf(at),
    )

    /** [edges] in a loop of a face on [surface], run so that from [test]'s middle the face lies towards [inward]. */
    private fun loopOf(edges: List<Edge>, surface: Surface, forward: Boolean, test: Edge, inward: Vec3): Loop {
        val loop = Loop(walk(edges.first().startVertex, edges))
        val at = test.midpoint
        val normal = surface.normal(surface.parameters(at)) * (if (forward) 1.0 else -1.0)
        val runs = test.curve.derivative((test.start + test.end) / 2)
        val wanted = ((normal cross runs) dot inward) > 0.0
        return if (loop.coedges.first { it.edge === test }.forward == wanted) loop else loop.reversed()
    }

    private fun closed(curve: Curve): Edge {
        val vertex = Vertex(curve.point(0.0))
        return Edge(curve, 0.0, checkNotNull(curve.period), vertex, vertex)
    }

    private fun sideForward(face: Face): Boolean = face.forward == convex

    /** The wedge between the sections at [from] and [to] of the path, ended flat at both. */
    private fun wedge(from: Double, to: Double): Body {
        if (useSpline && ball.surface is Pipe) {
            return outcomeOf { pipeWedge(from, to) }.orNull() ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a spline pipe wedge could not be fitted along this fillet",
                listOf(edge.midpoint),
                listOf(ball.first.name, ball.second.name),
            )
        }
        val (low, high) = Cut(from) to Cut(to)
        val middle = Cut((from + to) / 2)
        val onFirst = along(ball.firstContact, low.onFirst, high.onFirst, middle.onFirst.position)
        val onSecond = along(ball.secondContact, low.onSecond, high.onSecond, middle.onSecond.position)
        val apex = along(meetingThrough(from, to, low.apex.position, high.apex.position), low.apex, high.apex, middle.apex.position)
        val across = { one: Edge, other: Edge -> other.curve.point(other.parameterOf(one.midpoint)) - one.midpoint }
        val blend = Face(
            ball.surface,
            false,
            listOf(loopOf(listOf(onFirst, high.arc, onSecond, low.arc), ball.surface, false, onFirst, across(onFirst, onSecond))),
            blendName,
        )
        val side = { face: Face, contact: Edge, lowSide: Edge, highSide: Edge, tag: String ->
            val forward = sideForward(face)
            val loop = loopOf(listOf(apex, highSide, contact, lowSide), face.surface, forward, contact, across(contact, apex))
            Face(face.surface, forward, listOf(loop), FaceName("$name.$tag"))
        }
        return Body(
            listOf(
                blend,
                side(ball.first, onFirst, low.sideFirst, high.sideFirst, "first"),
                side(ball.second, onSecond, low.sideSecond, high.sideSecond, "second"),
                low.cap(-low.along, "low"),
                high.cap(high.along, "high"),
            ),
        )
    }

    private fun pipeWedge(from: Double, to: Double): Body? {
        val lo = min(from, to)
        val hi = max(from, to)
        val span = hi - lo
        val midU = (lo + hi) * 0.5
        val speedMid = path.derivative(midU).length
        if (span <= 0.0 || span * speedMid <= tolerance.linear) return null
        val (low, high) = Cut(lo) to Cut(hi)
        val middle = Cut(midU)
        val endCuts = PipeEndCuts(low.toPipeEnd(), high.toPipeEnd(), middle.toPipeEnd())
        val apex = along(meetingThrough(lo, hi, low.apex.position, high.apex.position), low.apex, high.apex, middle.apex.position)
        return PipeWedgeBuilder(ball, name, blendName, tolerance).build(lo..hi, speedMid, endCuts, apex, ::loopOf)
    }

    /** The wedge all the way round a closed path: three bands. */
    private fun ring(): Body {
        val (onFirst, onSecond, apex) = Triple(closed(ball.firstContact), closed(ball.secondContact), closed(edge.curve))
        val across = { one: Edge, other: Edge -> other.curve.point(other.curve.parameter(one.midpoint)) - one.midpoint }
        val band = { surface: Surface, forward: Boolean, one: Edge, other: Edge, named: FaceName ->
            val loops = listOf(one to other, other to one).map { (rim, opposite) ->
                loopOf(listOf(rim), surface, forward, rim, across(rim, opposite))
            }
            Face(surface, forward, loops, named)
        }
        return Body(
            listOf(
                band(ball.surface, false, onFirst, onSecond, blendName),
                band(ball.first.surface, sideForward(ball.first), apex, onFirst, FaceName("$name.first")),
                band(ball.second.surface, sideForward(ball.second), apex, onSecond, FaceName("$name.second")),
            ),
        )
    }

    /** The path's parameters at the edge's two ends, in order, the edge's middle between them. */
    private fun span(): Pair<Double, Double> {
        val (startAt, endAt) = path.parameter(edge.startVertex.position) to path.parameter(edge.endVertex.position)
        val period = path.period ?: return minOf(startAt, endAt) to maxOf(startAt, endAt)
        if (edge.isClosed) return startAt to startAt + period
        val ahead = (path.parameter(edge.midpoint) - startAt).mod(period) <= (endAt - startAt).mod(period)
        return if (ahead) startAt to startAt + (endAt - startAt).mod(period) else endAt to endAt + (startAt - endAt).mod(period)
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
            val corners = body.bounds.let { (min, max) ->
                listOf(min.x, max.x).flatMap { x -> listOf(min.y, max.y).flatMap { y -> listOf(min.z, max.z).map { z -> Vec3(x, y, z) } } }
            }
            (corners.maxOf { (it - from) dot heading.normalized() }.coerceAtLeast(0.0) + size) / heading.length
        }
        rest != null && edge.curve.period != null ->
            if (ending.isNotEmpty()) rest / 2 else periodicCarry(at, rest)
        curvedCarry && path is Parabola -> {
            val parabolaReach = size * 4.0
            speed(at).takeIf { it > tolerance.linear }?.let { parabolaReach / it } ?: 0.0
        }
        curvedCarry && path is IntersectionCurve && path.period == null -> clearOf(path.knots, at, way)
        else -> 0.0
    }

    /**
     * How far past an open periodic edge's end [at] the wedge carries when no wall ends it: far enough to
     * clear the end faces at [at], never so far that the two end caps meet round the circle.
     */
    private fun periodicCarry(at: Double, rest: Double): Double {
        val (from, to) = span()
        val spd = speed(at)
        if (spd <= tolerance.linear) return 0.0
        val maxShare = rest / 3.0
        val minReach = size * 4.0 / spd
        val halfSpan = (to - from) * 0.5
        return min(maxShare, max(minReach, halfSpan))
    }

    /**
     * How far along [knots] past [at], going [way], the ball's centre first stands a radius out past every other face at
     * the edge's end there; not at all where it never does.
     */
    private fun clearOf(knots: List<Double>, at: Double, way: Double): Double = clearing(knots, at, way).first

    /** How far past [at] the centre first stands clear, and whether the path ends before it does. */
    private fun clearing(knots: List<Double>, at: Double, way: Double): Pair<Double, Boolean> {
        val vertex = endAt(at)
        val heading = path.derivative(at) * way
        // A wall the path runs into ends the wedge where it stands ([ending]); the faces the path leaves through are passed.
        val ends = body.facesAt[vertex].orEmpty().filter { it.name !in own && (it.normalAt(vertex.position) dot heading) > 0.0 }
        if (ends.isEmpty()) return (if (!blockedAt(at)) 0.0 else size / speed(at)) to false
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

    /** Whether [other] rises from [face] along the edge [between] them: an inside corner there. */
    private fun rises(face: Face, other: Face, between: Edge): Boolean {
        val uses = face.loops.flatMap(Loop::coedges).firstOrNull { it.edge === between } ?: return false
        val at = between.midpoint
        val runs = between.curve.derivative((between.start + between.end) / 2).normalized() * (if (uses.forward) 1.0 else -1.0)
        return ((face.normalAt(at) cross runs) dot other.normalAt(at)) > tolerance.angular
    }

    /** The flat faces that end the wedge: the [walls] but, carried along a curved path, those it rolls by. */
    private val ending: List<Face> by lazy { walls.filterNot { curvedCarry && alongside(it) } }

    /**
     * The flat faces beside either of the wedge's two faces across an inside corner (filling, an outside one), which
     * stand in the ball's way, the whole edge lying to one side of each.
     */
    private val walls: List<Face> by lazy {
        listOf(ball.first, ball.second).flatMap { face ->
            face.edges.filter { it !== edge }.flatMap { between ->
                body.facesOn(between).filter { other ->
                    other.name !in own && other.surface is Plane && rises(face, other, between) == convex
                }
            }
        }.distinct().filter { wall ->
            val ahead = { p: Vec3 -> (wall.surface.signedDistance(p) * (if (wall.forward) 1.0 else -1.0)) * (if (convex) 1.0 else -1.0) }
            listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).all { ahead(it) >= -tolerance.linear }
        }
    }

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

    /** [tool] less what of it lies past each of the [ending] faces' planes. */
    private fun ended(tool: Body): Body = ending.fold(tool) { left, wall ->
        val plane = wall.surface as Plane
        val outward = plane.frame.z * (if (wall.forward == convex) 1.0 else -1.0)
        val box = left.bounds
        val half = box.size * 0.5
        val minDot = ((box.center - plane.frame.origin) dot outward) -
            (abs(outward.x) * half.x + abs(outward.y) * half.y + abs(outward.z) * half.z)
        if (minDot > tolerance.linear) return@fold left
        val reach = box.size.length + (box.center - plane.frame.origin).length
        val frame = Frame.fromZ(plane.frame.origin, outward)
        val corner = plane.frame.origin - (frame.x + frame.y) * reach - frame.z * (2 * reach)
        val past = Solids.box(Vec3(2 * reach, 2 * reach, 2 * reach), "$name.past", Frame(corner, frame.x, frame.y), tolerance).orFail()
        Booleans.subtract(left, past, tolerance).orFail()
    }

    /** Whether [lump] lies along the edge: its box holds the edge's middle. */
    private fun holdsEdge(lump: Body): Boolean = lump.bounds.contains(edge.midpoint, maxOf(tolerance.linear, body.fit))

    /** The solid cut or filled by all of [tool], and the lumps the tool holds of the solid, or, filling, holds outside it. */
    private fun cut(on: Body, tool: Body): Pair<Body, List<Body>> = if (convex) {
        val (made, taken) = Booleans.subtractSeeingTaken(on, tool, tolerance).orFail()
        made to taken.ifEmpty { Booleans.intersect(on, tool, tolerance).orFail().shells.map { Body(it) } }
    } else {
        Booleans.union(on, tool, tolerance).orFail() to Booleans.subtract(tool, on, tolerance).orFail().shells.map { Body(it) }
    }

    /** Fails where the wedge meets more of the solid than lies along its edge. */
    private fun aside(): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a blend past pieces of the body that lie side by side along its edge is not built yet",
        listOf(edge.midpoint),
        listOf(ball.first.name, ball.second.name),
    )

    /** A cut made, whether a lump it took along the edge reaches past an end, and whether it took only lumps along the edge. */
    private class Tried(val made: Body, val pastLow: Boolean, val pastHigh: Boolean, val isolated: Boolean) {
        val clean: Boolean get() = !pastLow && !pastHigh
    }

    /**
     * [on] with the edge filleted. The wedge is carried on past each free end; where the lump it then takes reaches
     * further past that end than the ball's own radius, it has run on into the volume there, and the cut is made again
     * with the wedge stopped at that end.
     */
    fun result(on: Body): Body {
        stillWanted()
        RevolvedRingCut(ball, blendName, tolerance, ::loopOf).apply(on)?.let { return it }
        val attempted = LinkedHashSet<Triple<Double, Double, Boolean>>()
        var firstFailed: Outcome.Failed? = null
        val tryRun = { stopLow: Boolean, stopHigh: Boolean ->
            stillWanted()
            val c = carry(stopLow, stopHigh)
            if (!attempted.add(Triple(c.low, c.high, wholeRim(c)))) {
                null
            } else {
                outcomeOf { tried(on, stopLow, stopHigh) }.also { out ->
                    if (out is Outcome.Failed && firstFailed == null) firstFailed = out
                }
            }
        }
        val firstTry = runCandidates(tryRun)
        if (firstTry is Outcome.Done) return firstTry.value
        firstFailed?.orFail()
        aside()
    }

    private fun runCandidates(tryRun: (Boolean, Boolean) -> Outcome<Tried>?): Outcome<Body>? {
        val cleanOf = { out: Outcome<Tried>? -> (out as? Outcome.Done)?.value?.takeIf { it.clean }?.made }
        if (!convex) cleanOf(tryRun(true, true))?.let { return Outcome.Done(it) }
        val firstTry = tryRun(false, false)
        val carried = (firstTry as? Outcome.Done)?.value
        val direct = carried?.takeIf { it.clean }?.made
            ?: carried?.let { cleanOf(tryRun(it.pastLow, it.pastHigh)) }
            ?: cleanOf(tryRun(true, true))
            ?: tryAsymmetric(tryRun)
        if (direct != null) return Outcome.Done(direct)
        return carried?.let { if (it.isolated) Outcome.Done(it.made) else aside() }
    }

    private fun tryAsymmetric(tryRun: (Boolean, Boolean) -> Outcome<Tried>?): Body? {
        if (edge.isClosed) return null
        val open = carry(stopLow = false, stopHigh = false)
        val modes = listOfNotNull(
            (false to true).takeIf { open.freeLow && open.low < open.from - tolerance.linear },
            (true to false).takeIf { open.freeHigh && open.high > open.to + tolerance.linear },
        )
        return modes.firstNotNullOfOrNull { (sLow, sHigh) ->
            (tryRun(sLow, sHigh) as? Outcome.Done)?.value?.takeIf { it.clean }?.made
        }
    }

    /** Where along the path the corners of [lumps] lie, counted round a closed path on the side of [middle]. */
    private fun reached(lumps: List<Body>, middle: Double): List<Double> = lumps.flatMap { it.vertices }.map { vertex ->
        val at = path.parameter(vertex.position)
        path.period?.let { at + it * round((middle - at) / it) } ?: at
    }

    /** How far the wedge goes: the edge's own [from] and [to] of the path, its ends [low] and [high], the ends left free. */
    private class Carry(val from: Double, val to: Double, val low: Double, val high: Double, val freeLow: Boolean, val freeHigh: Boolean)

    /** Whether any [ending] plane at [at] actually faces across the path rather than running tangent to it. */
    private fun blockedAt(at: Double): Boolean {
        if (ending.isEmpty()) return false
        val vertex = endAt(at)
        val atEnd = body.facesAt[vertex].orEmpty().toSet()
        val walls = ending.filter { it in atEnd }.ifEmpty { ending }
        val rawT = path.derivative(at)
        if (rawT.length <= tolerance.linear) return true
        val tangent = rawT.normalized()
        return walls.any { wall -> abs(wall.normalAt(vertex.position) dot tangent) > tolerance.angular }
    }

    /** Where the wedge ends past the edge's end [at], going [way]: at a joint, a ball's reach on where it is stopped, else carried. */
    private fun endPast(at: Double, way: Double, free: Boolean, rest: Double?): Double = when {
        endAt(at) in joints -> at
        free -> at + way * room(at, way, rest)
        !blockedAt(at) -> at
        else -> at + way * size / speed(at)
    }

    private fun carry(stopLow: Boolean, stopHigh: Boolean): Carry {
        val (from, to) = span()
        val rest = path.period?.let { it - (to - from) }
        val freeLow = endAt(from) !in joints && (edge.isClosed || !stopLow)
        val freeHigh = endAt(to) !in joints && (edge.isClosed || !stopHigh)
        return Carry(from, to, endPast(from, -1.0, freeLow, rest), endPast(to, 1.0, freeHigh, rest), freeLow, freeHigh)
    }

    /** Whether the wedge goes all the way round: a closed edge, or an arc of a rim that walls end, free at both ends. */
    private fun wholeRim(carry: Carry): Boolean =
        path.period != null && (edge.isClosed || (carry.freeLow && carry.freeHigh && ending.isNotEmpty() && edge.curve.period != null))

    private fun tried(on: Body, stopLow: Boolean, stopHigh: Boolean): Tried {
        val carry = carry(stopLow, stopHigh)
        val whole = wholeRim(carry)
        val tool = ended(if (whole) ring() else wedge(carry.low, carry.high))
        val (made, lumps) = cut(on, tool)
        val mine = lumps.filter(::holdsEdge)
        if (mine.isEmpty() && lumps.isNotEmpty()) aside()
        val ends = reached(mine, (carry.from + carry.to) / 2)
        val slack = { at: Double -> (size + maxOf(tolerance.linear, body.fit)) / speed(at) }
        val pastLow = !whole && carry.freeLow && ends.any { it < carry.from - slack(carry.from) }
        val pastHigh = !whole && carry.freeHigh && ends.any { it > carry.to + slack(carry.to) }
        val allMine = mine.size == lumps.size
        val done = if (allMine || pastLow || pastHigh) {
            made
        } else {
            trimOrIsolate(on, tool, ends, carry to whole, mine to lumps)
        }
        return Tried(done, pastLow, pastHigh, allMine || (!pastLow && !pastHigh))
    }

    private fun trimOrIsolate(
        on: Body,
        tool: Body,
        ends: List<Double>,
        scope: Pair<Carry, Boolean>,
        lumpSets: Pair<List<Body>, List<Body>>,
    ): Body = outcomeOf { again(on, ends, scope.first.low..scope.first.high, scope.second) }.orNull()
        ?: isolatedCut(on, tool, lumpSets.first, lumpSets.second)
        ?: aside()

    /** Isolates the single lump along our edge by clipping [tool] to a box strictly containing that lump and disjoint from others. */
    private fun isolatedCut(on: Body, tool: Body, mine: List<Body>, lumps: List<Body>): Body? =
        isolateCutLump(tool, mine to lumps, Triple(size, name, tolerance), { cut(on, it) }, ::holdsEdge)

    /** The cut made again with the wedge no longer than [ends], where the lumps along the edge lie, and the ball's reach past them. */
    private fun again(on: Body, ends: List<Double>, carried: ClosedFloatingPointRange<Double>, whole: Boolean): Body {
        val margin = { at: Double -> size / speed(at) }
        val (lowest, highest) = ends.min().let { it - margin(it) } to ends.max().let { it + margin(it) }
        val (start, end) = if (whole) lowest to highest else maxOf(carried.start, lowest) to minOf(carried.endInclusive, highest)
        if (path.period?.let { end - start >= it } == true) {
            aside()
        }
        val (made, lumps) = cut(on, ended(wedge(start, end)))
        if (!lumps.all(::holdsEdge)) {
            aside()
        }
        return made
    }

    companion object {
        /**
         * [body] with [edges] filleted: one edge, or a run of edges each running on into the next smoothly, the ball rolling
         * on over them, one wedge to each edge, the wedges meeting square to the path where the edges join. Null where the
         * edges are no such run, or where the solid so made is not sound.
         */
        fun of(body: Body, edges: List<Edge>, section: Section, name: String, asked: Tolerance): Body? {
            val tolerance = asked.over(body)
            val active = activeEdges(body, edges, section)?.takeUnless { list ->
                list.any { edge -> body.facesOn(edge).let { it.size == 2 && smoothAlong(edge, it[0], it[1], tolerance) } }
            } ?: return null
            stillWanted()
            val ends = active.filterNot(Edge::isClosed).flatMap { listOf(it.startVertex, it.endVertex) }
            val joints = ends.filterTo(LinkedHashSet()) { vertex -> ends.count { it === vertex } > 1 }
            val reach = body.runOnReach((section as? Section.Round)?.radius ?: 0.0)
            val piece = { edge: Edge, mode: Mode, drawn: Curve? ->
                val uses = body.facesOn(edge).map { face ->
                    val held = if (drawn != null && !runsInto(body, face, edge)) runOn(face, reach, tolerance) else face
                    held to face.loops.flatMap(Loop::coedges).first { it.edge === edge }
                }
                CarriedCut(body, joints, RollingBall(edge, uses, section, name, tolerance, drawn), name, tolerance, mode)
            }
            val plain = outcomeOf { active.map { piece(it, Mode.CURVED, null) } }.orNull()
            tryCurved(body, active, plain, piece, tolerance)?.let { return it }
            stillWanted()
            val uncurved = plain?.map { CarriedCut(body, joints, it.ball, name, tolerance, Mode.PLAIN) }
                ?: active.map { piece(it, Mode.PLAIN, null) }
            val fromSpline = uncurved.takeIf { it.any { c -> c.ball.surface is Pipe } }?.let { list ->
                val splinePieces = list.map { CarriedCut(body, joints, it.ball, name, tolerance, Mode.SPLINE) }
                outcomeOf { made(body, splinePieces, tolerance) }.orNull().also { stillWanted() }
            }
            return fromSpline ?: outcomeOf { made(body, uncurved, tolerance) }.orNull()
        }

        private fun tryCurved(
            body: Body,
            active: List<Edge>,
            plain: List<CarriedCut>?,
            piece: (Edge, Mode, Curve?) -> CarriedCut,
            tolerance: Tolerance,
        ): Body? {
            val curved = plain?.let { pieces ->
                outcomeOf {
                    active.zip(pieces).map { (edge, cut) -> if (cut.runsOut) piece(edge, Mode.CURVED, cut.path) else cut }
                }.orNull()
            }
            return curved?.takeIf { pieces -> pieces.any { it.carries } }
                ?.let { pieces -> outcomeOf { made(body, pieces, tolerance) }.orNull() }
        }

        private fun activeEdges(body: Body, edges: List<Edge>, section: Section): List<Edge>? {
            if (edges.isEmpty()) return null
            if (tangentChains(body, edges.take(1)).containsAll(edges)) return edges
            // Edges between the same pair of faces where a tiny sliver meets a long edge at a slight kink: carry the main edge over it.
            val samePair = edges.map { body.facesOn(it).mapTo(LinkedHashSet()) { f -> f.name } }.distinct().singleOrNull()
                ?.takeIf { it.size == 2 } != null
            val radius = (section as? Section.Round)?.radius ?: 0.0
            if (!samePair || radius <= 0.0) return null
            val sliverShare = 0.05
            val major = edges.filter { e -> e.startVertex.position.distanceTo(e.endVertex.position) > radius * sliverShare || e.isClosed }
            val minor = edges - major.toSet()
            val majorVerts = major.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
            return major.takeIf { it.isNotEmpty() && minor.all { m -> m.startVertex in majorVerts || m.endVertex in majorVerts } }
        }

        private fun made(body: Body, pieces: List<CarriedCut>, tolerance: Tolerance): Body? =
            pieces.fold(body) { cut, piece -> piece.result(cut) }.takeIf { BodyCheck.findingsSince(it, listOf(body), tolerance).isEmpty() }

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

internal fun isolateCutLump(
    tool: Body,
    lumpSets: Pair<List<Body>, List<Body>>,
    spec: Triple<Double, String, Tolerance>,
    cut: (Body) -> Pair<Body, List<Body>>,
    holdsEdge: (Body) -> Boolean,
): Body? {
    val (mine, lumps) = lumpSets
    val (size, name, tolerance) = spec
    val target = mine.singleOrNull() ?: return null
    val tb = target.bounds
    val capMargin = size * 0.25
    val gap = lumps.filter { it !== target }.minOfOrNull { other -> boxGap(tb, other.bounds) }
    val margin = gap?.let { min(capMargin, it * 0.4) }?.takeIf { it > tolerance.linear * 2.0 } ?: return null
    val clipBox = tb.grown(margin)
    val sizeVec = Vec3(clipBox.maxX - clipBox.minX, clipBox.maxY - clipBox.minY, clipBox.maxZ - clipBox.minZ)
    val clipFrame = Frame(Vec3(clipBox.minX, clipBox.minY, clipBox.minZ), Vec3.X, Vec3.Y)
    return Solids.box(sizeVec, "$name.iso", clipFrame, tolerance).orNull()
        ?.let { boxBody -> Booleans.intersect(tool, boxBody, tolerance).orNull() }
        ?.let { clipped -> outcomeOf { cut(clipped) }.orNull() }
        ?.let { (made, taken) -> made.takeIf { taken.isNotEmpty() && taken.all(holdsEdge) } }
}

internal fun boxGap(tb: Aabb, ob: Aabb): Double = maxOf(
    maxOf(tb.minX - ob.maxX, ob.minX - tb.maxX, 0.0),
    maxOf(tb.minY - ob.maxY, ob.minY - tb.maxY, 0.0),
    maxOf(tb.minZ - ob.maxZ, ob.minZ - tb.maxZ, 0.0),
)

private class PipeSectionEnd(
    val centre: Vec3,
    val along: Vec3,
    val contacts: Pair<Vertex, Vertex>,
    val cap: Pair<Vec3, Vec3>,
    val tiltedSides: Pair<Edge, Edge>,
) {
    val onFirst: Vertex get() = contacts.first
    val onSecond: Vertex get() = contacts.second
    val capOrigin: Vec3 get() = cap.first
    val capAxis: Vec3 get() = cap.second
    val sideFirstTilted: Edge get() = tiltedSides.first
    val sideSecondTilted: Edge get() = tiltedSides.second
}

private class PipeEndCuts(val low: PipeSectionEnd, val high: PipeSectionEnd, val middle: PipeSectionEnd)

private class PipeWedgeBuilder(
    private val ball: RollingBall,
    private val name: String,
    private val blendName: FaceName,
    private val tolerance: Tolerance,
) {
    private val path = ball.path
    private val size = ball.size

    private class ArcGrid(val lo: Double, val span: Double, val segs: Int, val deltaLow: Vec3, val deltaHigh: Vec3) {
        val vCount: Int = 3 * segs + 1
    }

    private class ArcFrame(
        val cProj: Vec3,
        val ends: Pair<Vec3, Vec3>,
        val basis: Pair<Vec3, Vec3>,
        val radii: Pair<Double, Double>,
        val theta: Double,
    )

    private fun footOn(surface: Surface, centre: Vec3): Vec3 = surface.point(surface.parameters(centre))

    fun build(
        range: ClosedFloatingPointRange<Double>,
        speedMid: Double,
        cuts: PipeEndCuts,
        apex: Edge,
        loopOf: (List<Edge>, Surface, Boolean, Edge, Vec3) -> Loop,
    ): Body? {
        val lo = range.start
        val hi = range.endInclusive
        val span = hi - lo
        val segs = pipeArcSegments(cuts.middle) ?: return null
        val grid = ArcGrid(lo, span, segs, cuts.low.capAxis - cuts.low.along, cuts.high.capAxis - cuts.high.along)
        val vKnots = pipeArcKnots(segs, grid.vCount)
        val rails = fitPipeRails(grid, lo, hi, speedMid) ?: return null
        return assemblePipeWedge(lo..hi, cuts, vKnots, rails, apex to loopOf)
    }

    private fun pipeArcSegments(middle: PipeSectionEnd): Int? {
        val midEA = (middle.onFirst.position - middle.centre).let { it - middle.along * (it dot middle.along) }
        val midEB = (middle.onSecond.position - middle.centre).let { it - middle.along * (it dot middle.along) }
        if (midEA.length <= tolerance.linear || midEB.length <= tolerance.linear) return null
        val midTheta = acos((midEA.normalized() dot midEB.normalized()).coerceIn(-1.0, 1.0))
        if (midTheta <= tolerance.angular) return null
        // Cubic Bezier circular arc radial error is size * alpha^6 / 27648; stay well below tolerance.linear.
        val maxAlpha = (tolerance.linear * 0.1 * 27648.0 / max(size, tolerance.linear)).pow(1.0 / 6.0)
        val minSegs = 2
        val maxSegs = 16
        return ceil(midTheta / max(maxAlpha, tolerance.angular)).toInt().coerceIn(minSegs, maxSegs)
    }

    private fun pipeArcKnots(segs: Int, vCount: Int): List<Double> {
        val order = 4
        val mult = 3
        return buildList(vCount + order) {
            repeat(order) { add(0.0) }
            for (k in 1 until segs) {
                val kv = k.toDouble() / segs
                repeat(mult) { add(kv) }
            }
            repeat(order) { add(1.0) }
        }
    }

    private fun pipeArcPoints(u: Double, grid: ArcGrid): List<Vec3>? {
        stillWanted()
        val c = path.point(u)
        val al = path.derivative(u).takeIf { it.length > 0.0 }?.normalized() ?: return null
        val pA = footOn(ball.first.surface, c)
        val pB = footOn(ball.second.surface, c)
        val chord = pB - pA
        val chordDir = chord.takeIf { it.length > tolerance.linear }?.let { it / it.length }
        return chordDir?.let { dir ->
            val f = ((u - grid.lo) / grid.span).coerceIn(0.0, 1.0)
            val nRaw = al + grid.deltaLow * ((1.0 - f) * (1.0 - f)) + grid.deltaHigh * (f * f)
            val nProj = nRaw - dir * (nRaw dot dir)
            val nPlane = if (nProj.length > tolerance.angular) nProj.normalized() else al
            arcFrameOf(c - nPlane * ((c - pA) dot nPlane), pA, pB)?.let { sampleBezierArc(it, grid.segs) }
        }
    }

    private fun arcFrameOf(cProj: Vec3, pA: Vec3, pB: Vec3): ArcFrame? {
        val rA = pA - cProj
        val rB = pB - cProj
        val lenA = rA.length
        val lenB = rB.length
        if (lenA <= tolerance.linear || lenB <= tolerance.linear) return null
        val e1 = rA / lenA
        val uB = rB / lenB
        val cosT = (e1 dot uB).coerceIn(-1.0, 1.0)
        val theta = acos(cosT)
        val e2Raw = uB - e1 * cosT
        val valid = theta > tolerance.angular && e2Raw.length > tolerance.angular
        return if (valid) ArcFrame(cProj, pA to pB, e1 to e2Raw.normalized(), lenA to lenB, theta) else null
    }

    private fun sampleBezierArc(frame: ArcFrame, segs: Int): List<Vec3> {
        val (pA, pB) = frame.ends
        val (e1, e2) = frame.basis
        val (lenA, lenB) = frame.radii
        val alpha = frame.theta / segs
        val kScale = (4.0 / 3.0) * tan(alpha / 4.0)
        val pts = ArrayList<Vec3>(3 * segs + 1)
        for (s in 0 until segs) {
            val f0 = s.toDouble() / segs
            val f1 = (s + 1).toDouble() / segs
            val a0 = s * alpha
            val a1 = (s + 1) * alpha
            val c0 = cos(a0)
            val s0 = sin(a0)
            val c1 = cos(a1)
            val s1 = sin(a1)
            val rad0 = lenA * (1.0 - f0) + lenB * f0
            val rad1 = lenA * (1.0 - f1) + lenB * f1
            val q0 = if (s == 0) pA else frame.cProj + (e1 * c0 + e2 * s0) * rad0
            val q3 = if (s == segs - 1) pB else frame.cProj + (e1 * c1 + e2 * s1) * rad1
            val t0 = -e1 * s0 + e2 * c0
            val t1 = -e1 * s1 + e2 * c1
            if (s == 0) pts += q0
            pts += q0 + t0 * (kScale * rad0)
            pts += q3 - t1 * (kScale * rad1)
            pts += q3
        }
        return pts
    }

    private fun fitPipeRails(grid: ArcGrid, lo: Double, hi: Double, speedMid: Double): List<BSplineCurve>? {
        val cache = LinkedHashMap<Double, List<Vec3>?>()
        fun arcPoints(u: Double): List<Vec3>? = cache.getOrPut(u) { pipeArcPoints(u, grid) }
        val lowPts = arcPoints(lo) ?: return null
        val checkShares = listOf(0.25, 0.5, 0.75, 1.0)
        if (checkShares.any { arcPoints(lo + grid.span * it) == null }) return null
        val h = grid.span * sqrt(tolerance.linear / max(grid.span * speedMid, 1.0)).coerceIn(1e-6, 1e-3)
        var broken = false
        fun evalRail(u: Double, j: Int): Vec3 = arcPoints(u)?.get(j) ?: run {
            broken = true
            lowPts[j]
        }
        fun derivRail(u: Double, j: Int): Vec3 {
            val a = max(lo, u - h)
            val b = min(hi, u + h)
            return (evalRail(b, j) - evalRail(a, j)) / (b - a)
        }
        val railSpecs = (0 until grid.vCount).map { j ->
            ({ u: Double -> evalRail(u, j) }) to ({ u: Double -> derivRail(u, j) })
        }
        val rails = hermitesThrough(railSpecs, lo, hi, tolerance.linear * 0.5)
        return rails.takeUnless { broken }
    }

    private fun assemblePipeWedge(
        range: ClosedFloatingPointRange<Double>,
        cuts: PipeEndCuts,
        vKnots: List<Double>,
        rails: List<BSplineCurve>,
        extra: Pair<Edge, (List<Edge>, Surface, Boolean, Edge, Vec3) -> Loop>,
    ): Body? {
        val (lo, hi) = range.start to range.endInclusive
        val (low, high, middle) = Triple(cuts.low, cuts.high, cuts.middle)
        val (apex, loopOf) = extra
        val cubic = 3
        val midU = (lo + hi) * 0.5
        val net = rails.first().points.indices.map { i -> rails.map { it.points[i] } }
        val blendSurf = BSplineSurface(cubic, cubic, rails.first().knots, vKnots, net)
        val onFirst = Edge(rails.first(), lo, hi, low.onFirst, high.onFirst)
        val onSecond = Edge(rails.last(), lo, hi, low.onSecond, high.onSecond)
        val lowArc = Edge(BSplineCurve(cubic, vKnots, net.first()), 0.0, 1.0, low.onFirst, low.onSecond)
        val highArc = Edge(BSplineCurve(cubic, vKnots, net.last()), 0.0, 1.0, high.onFirst, high.onSecond)
        val midPt = blendSurf.point(Vec2(midU, 0.5))
        val blendForward = (blendSurf.normal(Vec2(midU, 0.5)) dot (middle.centre - midPt)) > 0.0
        val across = { one: Edge, other: Edge -> other.curve.point(other.parameterOf(one.midpoint)) - one.midpoint }
        val blendLoop = loopOf(listOf(onFirst, highArc, onSecond, lowArc), blendSurf, blendForward, onFirst, across(onFirst, onSecond))
        val blend = Face(blendSurf, blendForward, listOf(blendLoop), blendName)
        fun orientOpposite(edges: List<Edge>, shared: Edge): Loop {
            val loop = Loop(walk(edges.first().startVertex, edges))
            val sharedForward = blendLoop.coedges.first { it.edge === shared }.forward
            return if (loop.coedges.first { it.edge === shared }.forward != sharedForward) loop else loop.reversed()
        }
        val side = { face: Face, contact: Edge, lowSide: Edge, highSide: Edge, tag: String ->
            val loop = orientOpposite(listOf(apex, highSide, contact, lowSide), contact)
            Face(face.surface, face.forward == ball.convex, listOf(loop), FaceName("$name.$tag"))
        }
        val lowCap = Face(
            Plane(Frame.fromZ(low.capOrigin, -low.capAxis)),
            true,
            listOf(orientOpposite(listOf(lowArc, low.sideFirstTilted, low.sideSecondTilted), lowArc)),
            FaceName("$name.low"),
        )
        val highCap = Face(
            Plane(Frame.fromZ(high.capOrigin, high.capAxis)),
            true,
            listOf(orientOpposite(listOf(highArc, high.sideFirstTilted, high.sideSecondTilted), highArc)),
            FaceName("$name.high"),
        )
        val built = Body(
            listOf(
                blend,
                side(ball.first, onFirst, low.sideFirstTilted, high.sideFirstTilted, "first"),
                side(ball.second, onSecond, low.sideSecondTilted, high.sideSecondTilted, "second"),
                lowCap,
                highCap,
            ),
        )
        return built.takeIf { BodyCheck.findings(it, tolerance).isEmpty() }
    }
}

private class RevolvedRingCut(
    private val ball: RollingBall,
    private val blendName: FaceName,
    private val tolerance: Tolerance,
    private val loopOf: (List<Edge>, Surface, Boolean, Edge, Vec3) -> Loop,
) {
    private val edge = ball.edge

    private fun closed(curve: Curve): Edge {
        val vertex = Vertex(curve.point(0.0))
        return Edge(curve, 0.0, checkNotNull(curve.period), vertex, vertex)
    }

    private fun circleOf(curve: Curve): Circle? {
        if (curve is Circle) return curve
        val period = curve.period ?: return null
        val quarter = 0.25
        val half = 0.5
        val p0 = curve.point(0.0)
        val a = curve.point(period * quarter) - p0
        val b = curve.point(period * half) - p0
        val n = a cross b
        val n2 = n dot n
        if (n2 <= tolerance.linear * tolerance.linear) return null
        val center = p0 + ((b * (a dot a) - a * (b dot b)) cross n) / (2.0 * n2)
        val rVec = p0 - center
        val radius = rVec.length.takeIf { it > tolerance.linear } ?: return null
        val circle = Circle(Frame.fromZ(center, n.normalized(), rVec), radius)
        val samples = 8
        val ok = (0 until samples).all { i ->
            val p = curve.point(period * i / samples.toDouble())
            circle.point(circle.parameter(p)).distanceTo(p) <= tolerance.linear
        }
        return circle.takeIf { ok }
    }

    /** Direct topology replacement for a closed coaxial circular edge where both contacts lie inside the adjacent faces. */
    fun apply(on: Body): Body? {
        if (!edge.isClosed || ball.path !is Circle) return null
        val cFirst = circleOf(ball.firstContact) ?: return null
        val cSecond = circleOf(ball.secondContact) ?: return null
        val faceA = on.faceCalled(ball.first.name) ?: return null
        val faceB = on.faceCalled(ball.second.name) ?: return null
        val onFirst = closed(cFirst)
        val onSecond = closed(cSecond)
        val inA = faceA.locate(onFirst.midpoint, tolerance) == Containment.INSIDE
        val inB = faceB.locate(onSecond.midpoint, tolerance) == Containment.INSIDE
        return when {
            inA && inB -> revolvedBothInside(on, faceA, faceB, onFirst, onSecond)
            inA -> revolvedOverNarrow(on, faceA, onFirst, faceB, onSecond)
            inB -> revolvedOverNarrow(on, faceB, onSecond, faceA, onFirst)
            else -> null
        }
    }

    private fun orientClosedLoop(face: Face, oldEdge: Edge, newEdge: Edge): Loop? {
        val oldLoop = face.loops.firstOrNull { loop -> loop.coedges.singleOrNull()?.edge === oldEdge } ?: return null
        val oldUse = oldLoop.coedges.single()
        val oldDir = oldEdge.curve.derivative(oldEdge.start) * (if (oldUse.forward) 1.0 else -1.0)
        val newAt = newEdge.curve.parameter(oldEdge.curve.point(oldEdge.start))
        val newDir = newEdge.curve.derivative(newAt)
        return Loop(listOf(Coedge(newEdge, (oldDir dot newDir) >= 0.0)))
    }

    private fun replaceClosedLoop(face: Face, oldEdge: Edge, newLoop: Loop): Face = Face(
        face.surface,
        face.forward,
        face.loops.map { if (it.coedges.singleOrNull()?.edge === oldEdge) newLoop else it },
        face.name,
        face.origins,
    )

    private fun revolvedBand(surface: Surface, rimA: Edge, rimB: Edge): Face {
        val across = { one: Edge, other: Edge -> other.curve.point(other.curve.parameter(one.midpoint)) - one.midpoint }
        val loops = listOf(rimA to rimB, rimB to rimA).map { (rim, opposite) ->
            loopOf(listOf(rim), surface, ball.convex, rim, across(rim, opposite))
        }
        return Face(surface, ball.convex, loops, blendName)
    }

    private fun revolvedBothInside(on: Body, faceA: Face, faceB: Face, onFirst: Edge, onSecond: Edge): Body? {
        val loopA = orientClosedLoop(faceA, edge, onFirst) ?: return null
        val loopB = orientClosedLoop(faceB, edge, onSecond) ?: return null
        val newFaceA = replaceClosedLoop(faceA, edge, loopA)
        val newFaceB = replaceClosedLoop(faceB, edge, loopB)
        val blend = revolvedBand(ball.surface, onFirst, onSecond)
        val rebuilt = Body(
            on.faces.map {
                when {
                    it === faceA -> newFaceA
                    it === faceB -> newFaceB
                    else -> it
                }
            } + blend,
        )
        return rebuilt.takeIf { BodyCheck.findingsSince(it, listOf(on), tolerance).isEmpty() }
    }

    private fun revolvedOverNarrow(on: Body, keptFace: Face, keptContact: Edge, narrowFace: Face, missedContact: Edge): Body? {
        val torus = ball.surface as? Torus ?: return null
        if (narrowFace.loops.size != 2 || narrowFace.loops.any { it.coedges.size != 1 }) return null
        val farEdge = narrowFace.loops.map { it.coedges.single().edge }.singleOrNull { it !== edge } ?: return null
        val capFace = on.facesOn(farEdge).singleOrNull { it !== narrowFace } ?: return null
        val meetCircle = revolvedCapCircle(torus, capFace, farEdge, missedContact) ?: return null
        val meetEdge = closed(meetCircle)
        val keptLoop = orientClosedLoop(keptFace, edge, keptContact) ?: return null
        val capLoop = orientClosedLoop(capFace, farEdge, meetEdge) ?: return null
        val newKept = replaceClosedLoop(keptFace, edge, keptLoop)
        val newCap = replaceClosedLoop(capFace, farEdge, capLoop)
        val blend = revolvedBand(torus, keptContact, meetEdge)
        val rebuilt = Body(
            on.faces.mapNotNull {
                when {
                    it === narrowFace -> null
                    it === keptFace -> newKept
                    it === capFace -> newCap
                    else -> it
                }
            } + blend,
        )
        return rebuilt.takeIf { BodyCheck.findingsSince(it, listOf(on), tolerance).isEmpty() }
    }

    private fun revolvedCapCircle(torus: Torus, capFace: Face, farEdge: Edge, missedContact: Edge): Circle? =
        when (val capSurf = capFace.surface) {
            is Plane -> planeCapCircle(torus, capSurf, missedContact)
            is Cylinder -> cylinderCapCircle(torus, capFace, capSurf, farEdge, missedContact)
            else -> null
        }

    private fun planeCapCircle(torus: Torus, capSurf: Plane, missedContact: Edge): Circle? {
        val axis = torus.frame.z
        val dz = (capSurf.frame.origin - torus.frame.origin) dot axis
        val radSq = torus.minor * torus.minor - dz * dz
        if ((capSurf.frame.z cross axis).length > tolerance.angular || radSq <= tolerance.linear * tolerance.linear) return null
        val dr = sqrt(radSq)
        val missOffset = missedContact.midpoint - torus.frame.origin
        val rMiss = (missOffset - axis * (missOffset dot axis)).length
        val rMeet = if (rMiss >= torus.major) torus.major + dr else torus.major - dr
        return rMeet.takeIf { it > tolerance.linear }?.let {
            Circle(Frame(torus.frame.origin + axis * dz, torus.frame.x, torus.frame.y), it)
        }
    }

    private fun cylinderCapCircle(torus: Torus, capFace: Face, capSurf: Cylinder, farEdge: Edge, missedContact: Edge): Circle? {
        val axis = torus.frame.z
        val dr = capSurf.radius - torus.major
        val dzSq = torus.minor * torus.minor - dr * dr
        val coaxial = (capSurf.frame.z cross axis).length <= tolerance.angular &&
            capSurf.frame.offAxis(torus.frame.origin) <= tolerance.linear
        if (!coaxial || dzSq <= tolerance.linear * tolerance.linear) return null
        val dz = sqrt(dzSq)
        val zMeet = if (((missedContact.midpoint - torus.frame.origin) dot axis) >= 0.0) dz else -dz
        val farZ = (farEdge.midpoint - torus.frame.origin) dot axis
        val clearsOther = capFace.edges.filter { it !== farEdge }.all { other ->
            val oz = (other.midpoint - torus.frame.origin) dot axis
            (oz - zMeet) * (oz - farZ) > tolerance.linear * tolerance.linear
        }
        return clearsOther.takeIf { it }?.let {
            Circle(Frame(torus.frame.origin + axis * zMeet, torus.frame.x, torus.frame.y), capSurf.radius)
        }
    }
}
