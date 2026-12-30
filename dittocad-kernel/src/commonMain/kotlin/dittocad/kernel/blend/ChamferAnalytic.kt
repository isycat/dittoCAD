package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin

internal class ChamferAnalytic(private val ctx: CarriedChamferContext) {
    private val fit = ctx.fit
    private val size = ctx.size
    private val half = 0.5
    private val quarter = 0.25
    private val two = 2.0
    private val four = 4.0
    private val tightConcaveShare = 0.05
    private val circleCarryShare = 0.45
    private val circleWallShare = 0.2
    private val standing = StandingEnds(ctx)

    /**
     * Whether [applyLine] already tried the uncarried planar prism along `[from, to]`, which
     * [ChamferCurveSweep.applyPlanarBevel] would duplicate.
     */
    var triedStoppedPlanarLine = false
        private set

    private class Attempt(val made: Body, val pastLow: Boolean, val pastHigh: Boolean)

    private class CutLumps(val tool: Body, val mine: List<Body>, val all: List<Body>)

    private class LineSetup(
        val line: Line,
        val frame: Frame,
        val poly: List<Vec2>,
        val span: Pair<Double, Double>,
        val free: Pair<Boolean, Boolean>,
        val carry: Double,
    ) {
        val dir: Vec3 get() = frame.z
        val from: Double get() = span.first
        val to: Double get() = span.second
        val freeLow: Boolean get() = free.first
        val freeHigh: Boolean get() = free.second
    }

    private class CircleSetup(
        val circle: Circle,
        val poly: List<Vec2>,
        val revAxis: Axis2,
        val span: Pair<Double, Double>,
        val free: Pair<Boolean, Boolean>,
        val reaches: Triple<Double, Double, Pair<Double, Double>>,
    ) {
        val axis: Vec3 get() = circle.frame.z
        val origin: Vec3 get() = circle.frame.origin
        val from: Double get() = span.first
        val to: Double get() = span.second
        val freeLow: Boolean get() = free.first
        val freeHigh: Boolean get() = free.second
        val rest: Double get() = reaches.first
        val carry: Double get() = reaches.second
        val endReaches: Pair<Double, Double> get() = reaches.third
    }

    fun applyLine(on: Body, line: Line): Body? {
        val setup = buildLineSetup(line) ?: return null
        val firstRange = lineRange(setup, stopLow = false, stopHigh = false)
        val firstTry = outcomeOf { runLineMode(on, setup, stopLow = false, stopHigh = false) }.orNull()
        val cleanFirst = cleanOf(firstTry)
        val stopLow = firstTry?.pastLow ?: true
        val stopHigh = firstTry?.pastHigh ?: true
        return when {
            cleanFirst != null -> cleanFirst
            firstTry != null && !stopLow && !stopHigh -> null
            firstTry == null && lineRange(setup, stopLow, stopHigh) == firstRange -> null
            else -> cleanOf(outcomeOf { runLineMode(on, setup, stopLow, stopHigh) }.orNull())
        }
    }

    private fun lineRange(s: LineSetup, stopLow: Boolean, stopHigh: Boolean): Pair<Double, Double> =
        (s.from - linePad(lowVertex, stopLow, s.carry)) to (s.to + linePad(highVertex, stopHigh, s.carry))

    private fun cleanOf(attempt: Attempt?): Body? = attempt?.takeIf { !it.pastLow && !it.pastHigh }?.made?.takeIf(ctx::leavesNoWall)

    private fun buildLineSetup(line: Line): LineSetup? {
        val mid = ctx.edge.midpoint
        val dir = line.direction.normalized()
        val intoA = (ctx.first.normalAt(mid) cross dir).normalized()
        val intoB = (dir cross ctx.second.normalAt(mid)).normalized()
        val pA = offsetOnStraight(ctx.first, mid, dir, intoA, ctx.d1)
        val pB = offsetOnStraight(ctx.second, mid, dir, intoB, ctx.d2)
        if (pA == null || pB == null || pA.distanceTo(pB) <= fit.linear) return null
        val frame = Frame.fromZ(line.origin, dir)
        val from = min(ctx.edge.start, ctx.edge.end)
        val to = max(ctx.edge.start, ctx.edge.end)
        val freeLow = ctx.isFree(lowVertex)
        val freeHigh = ctx.isFree(highVertex)
        val carry = max(size * four, (to - from) * half)
        val overhang = { depth: Double -> if (ctx.convex) size else ChamferCurveSweep(ctx).insideOverhang(depth) }
        return sectionTriangle(frame, mid, pA to pB, fit, overhang)?.let { poly ->
            val section = ctx.noses.deepened(poly) { way -> Vec2(way dot frame.x, way dot frame.y) }
            LineSetup(line, frame, section, from to to, freeLow to freeHigh, carry)
        }
    }

    private fun runLineMode(on: Body, s: LineSetup, stopLow: Boolean, stopHigh: Boolean): Attempt? {
        val (low, high) = lineRange(s, stopLow, stopHigh)
        recordStoppedPlanar(s, low, high)
        val toolFrame = Frame(s.line.point(low), s.frame.x, s.frame.y)
        val wedge = Solids.extrude(Profile.polygon(s.poly), toolFrame, high - low, "${ctx.name}.chamfer", fit).orFail()
        val clipped = ctx.ended(wedge)
        if (endStands(on, clipped, WedgeNames.EXTRUDED, hasFixedEnd(s.freeLow to s.freeHigh, stopLow to stopHigh))) return null
        val (made, lumps) = ctx.cut(on, clipped)
        val mine = ctx.atEdge(lumps)
        if (mine.isEmpty() && lumps.isNotEmpty()) return null
        val ps = mine.flatMap { it.vertices }.map { (it.position - s.line.origin) dot s.dir }
        val slack = maxOf(size, ctx.curvedEnds.reach, ctx.noses.reach) + max(fit.linear, ctx.body.fit)
        val pastLow = pastReach(s.freeLow, stopLow, ps) { it < s.from - slack }
        val pastHigh = pastReach(s.freeHigh, stopHigh, ps) { it > s.to + slack }
        val done = if (mine.size == lumps.size || pastLow || pastHigh) {
            made
        } else {
            trimLineLump(on, CutLumps(clipped, mine, lumps), s, max(low, ps.min() - size) to min(high, ps.max() + size))
        }
        return done?.let { Attempt(it, pastLow, pastHigh) }
    }

    private fun recordStoppedPlanar(s: LineSetup, low: Double, high: Double) {
        if (isPlainPlanarLine() && low == s.from && high == s.to) triedStoppedPlanarLine = true
    }

    private fun hasFixedEnd(free: Pair<Boolean, Boolean>, stops: Pair<Boolean, Boolean>): Boolean =
        listOf(free.first to stops.first, free.second to stops.second).any { (isFree, stopped) -> !isFree || stopped }

    private fun pastReach(free: Boolean, stopped: Boolean, values: List<Double>, beyond: (Double) -> Boolean): Boolean =
        free && !stopped && values.any(beyond)

    private fun isPlainPlanarLine(): Boolean = ctx.convex &&
        listOf(ctx.first, ctx.second).all { it.surface is Plane } &&
        hasNoBoundingWalls()

    private fun hasNoBoundingWalls(): Boolean =
        ctx.curvedEnds.isEmpty && listOf(ctx.farWalls, ctx.noses.walls, ctx.roundWalls).all { it.isEmpty() }

    private fun endStands(on: Body, tool: Body, names: WedgeNames, fixed: Boolean): Boolean {
        val stands = standing.of(on, tool, names)
        val doomed = stands.isNotEmpty() && (fixed || stands.size == 2)
        if (doomed) StandingEndsWork.analyticSkips++
        return doomed
    }

    private val lowVertex = if (ctx.edge.start <= ctx.edge.end) ctx.edge.startVertex else ctx.edge.endVertex
    private val highVertex = if (ctx.edge.start <= ctx.edge.end) ctx.edge.endVertex else ctx.edge.startVertex

    private fun linePad(end: Vertex, stopped: Boolean, carry: Double): Double =
        if (ctx.convex && ctx.isFree(end) && !stopped) carry else endReach(end)

    /**
     * Whether what is added along an inside edge stops at [end], on the plane it shares with the next picked edge's
     * ([ChamferAsk.across]): past it, it would stand beside that one's. What an outside edge's takes past it, the next one takes too.
     */
    private fun meetsNextAt(end: Vertex): Boolean = !ctx.convex && end in ctx.joints && ctx.ask.across(end) != null

    /** How far past [end] the wedge reaches where nothing else carries it on: to the walls beside it, or a curved face it ends on. */
    private fun endReach(end: Vertex): Double = if (ctx.stopsAt(end) ||
        meetsNextAt(end)
    ) {
        0.0
    } else {
        max(if (ctx.walls.isEmpty()) 0.0 else size, maxOf(ctx.curvedEnds.reachAt(end), ctx.noses.reachAt(end)))
    }

    private fun trimLineLump(on: Body, cut: CutLumps, s: LineSetup, bounds: Pair<Double, Double>): Body? {
        val (lo, hi) = bounds
        val trimmed = ctx.ended(
            Solids.extrude(Profile.polygon(s.poly), Frame(s.line.point(lo), s.frame.x, s.frame.y), hi - lo, "${ctx.name}.chamfer", fit)
                .orFail(),
        )
        val (m2, l2) = ctx.cut(on, trimmed)
        return if (ctx.allAtEdge(l2)) m2 else ctx.isolatedCut(on, cut.tool, cut.mine, cut.all)
    }

    fun applyCircle(on: Body, circle: Circle): Body? {
        val axis = circle.frame.z
        val origin = circle.frame.origin
        if (!coaxialWith(ctx.first, origin, axis) || !coaxialWith(ctx.second, origin, axis)) return null
        val mid = circle.point((ctx.edge.start + ctx.edge.end) * half)
        val radial = ((mid - origin) - axis * ((mid - origin) dot axis)).normalized()
        val tangent = (axis cross radial).normalized()
        val pA = offsetOnCoaxial(ctx.first, mid, axis to radial, (ctx.first.normalAt(mid) cross tangent).normalized(), ctx.d1)
        val pB = offsetOnCoaxial(ctx.second, mid, axis to radial, (tangent cross ctx.second.normalAt(mid)).normalized(), ctx.d2)
        if (pA == null || pB == null) return null
        val meridianFrame = Frame(origin, radial, axis)
        val valid = pA.distanceTo(pB) > fit.linear && (pA - origin) dot radial > fit.linear && (pB - origin) dot radial > fit.linear
        return meridianTriangle(meridianFrame, mid, pA, pB)?.takeIf { valid }?.let {
            val poly = ctx.noses.deepened(it) { way -> Vec2(way dot meridianFrame.x, way dot meridianFrame.y) }
            applyCircleWithPoly(on, circle, meridianFrame, poly)
        }
    }

    private fun applyCircleWithPoly(on: Body, circle: Circle, meridianFrame: Frame, poly: List<Vec2>): Body? {
        val revAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        if (ctx.edge.isClosed) return applyClosedCircle(on, meridianFrame, poly, revAxis)
        val setup = buildCircleSetup(circle, poly, revAxis)
        val failedRanges = LinkedHashSet<Pair<Double, Double>>()
        val firstTry = tryCircleMode(on, setup, false to false, carryConcave = false, failedRanges)
        val cleanFirst = cleanOf(firstTry)
        val stops = (firstTry?.pastLow ?: true) to (firstTry?.pastHigh ?: true)
        val secondRange = circleArcRange(setup, stops, carryConcave = false)
        val movedPast = firstTry != null && (firstTry.pastLow || firstTry.pastHigh)
        val second = if (cleanFirst == null && (movedPast || secondRange !in failedRanges)) {
            cleanOf(tryCircleMode(on, setup, stops, carryConcave = false, failedRanges))
        } else {
            null
        }
        return when {
            cleanFirst != null -> cleanFirst
            second != null || ctx.convex -> second
            circleArcRange(setup, false to false, carryConcave = true) in failedRanges -> null
            else -> cleanOf(tryCircleMode(on, setup, false to false, carryConcave = true, failedRanges))
        }
    }

    private fun tryCircleMode(
        on: Body,
        setup: CircleSetup,
        stops: Pair<Boolean, Boolean>,
        carryConcave: Boolean,
        failedRanges: MutableSet<Pair<Double, Double>>,
    ): Attempt? {
        val range = circleArcRange(setup, stops, carryConcave)
        val out = outcomeOf { runCircleMode(on, setup, stops, carryConcave) }.orNull()
        if (out == null || (!out.pastLow && !out.pastHigh)) failedRanges += range
        return out
    }

    private fun applyClosedCircle(on: Body, meridianFrame: Frame, poly: List<Vec2>, revAxis: Axis2): Body? =
        Solids.revolve(Profile.polygon(poly), meridianFrame, revAxis, TWO_PI, "${ctx.name}.chamfer", fit).orNull()?.let { tool ->
            val (made, lumps) = ctx.cut(on, ctx.ended(tool))
            made.takeIf { lumps.isNotEmpty() && ctx.allAtEdge(lumps) && ctx.leavesNoWall(it) }
        }

    private fun buildCircleSetup(circle: Circle, poly: List<Vec2>, revAxis: Axis2): CircleSetup {
        val from = min(ctx.edge.start, ctx.edge.end)
        val to = max(ctx.edge.start, ctx.edge.end)
        val freeLow = ctx.isFree(lowVertex)
        val freeHigh = ctx.isFree(highVertex)
        val rest = TWO_PI - (to - from)
        val carry = min(rest * circleCarryShare, max(size * four / circle.radius, (to - from) * half))
        val endReaches = min(rest * circleWallShare, endReach(lowVertex) / circle.radius) to
            min(rest * circleWallShare, endReach(highVertex) / circle.radius)
        return CircleSetup(circle, poly, revAxis, from to to, freeLow to freeHigh, Triple(rest, carry, endReaches))
    }

    private fun runCircleMode(on: Body, s: CircleSetup, stops: Pair<Boolean, Boolean>, carryConcave: Boolean): Attempt? {
        val (low, high) = circleArcRange(s, stops, carryConcave)
        val tool = revolveArc(s, low, (high - low).coerceAtMost(TWO_PI))
        val fixed = carryConcave || hasFixedEnd(s.freeLow to s.freeHigh, stops)
        if (endStands(on, tool, WedgeNames.REVOLVED, fixed)) return null
        val (made, lumps) = ctx.cut(on, tool)
        val mine = ctx.atEdge(lumps)
        if (mine.isEmpty() && lumps.isNotEmpty()) return null
        val angles = circleReachAngles(s, mine)
        val slack = (maxOf(size, ctx.curvedEnds.reach, ctx.noses.reach) + max(fit.linear, ctx.body.fit)) / s.circle.radius
        val pastLow = pastReach(s.freeLow, stops.first, angles) { it < s.from - slack }
        val pastHigh = pastReach(s.freeHigh, stops.second, angles) { it > s.to + slack }
        val done = if (mine.size == lumps.size || pastLow || pastHigh) {
            made
        } else {
            val bounds = max(low, angles.min() - size / s.circle.radius) to min(high, angles.max() + size / s.circle.radius)
            trimCircleLump(on, CutLumps(tool, mine, lumps), s, bounds)
        }
        return done?.takeIf { pastLow || pastHigh || BodyCheck.wholeSince(it, listOf(on), fit) }
            ?.let { Attempt(it, pastLow, pastHigh) }
    }

    private fun circleArcRange(s: CircleSetup, stops: Pair<Boolean, Boolean>, carryConcave: Boolean): Pair<Double, Double> {
        val step = { free: Boolean, reach: Double ->
            when {
                !free -> reach
                ctx.convex -> s.carry
                carryConcave -> max(reach, min(s.rest * circleWallShare, size / s.circle.radius))
                else -> reach
            }
        }
        val lowStep = step(s.freeLow && !stops.first, s.endReaches.first)
        val highStep = step(s.freeHigh && !stops.second, s.endReaches.second)
        return (s.from - lowStep) to (s.to + highStep)
    }

    private fun circleReachAngles(s: CircleSetup, mine: List<Body>): List<Double> {
        val midA = (s.from + s.to) * half
        return mine.flatMap { it.vertices }.map { v ->
            val a = s.circle.parameter(v.position)
            a + TWO_PI * round((midA - a) / TWO_PI)
        }
    }

    private fun revolveArc(s: CircleSetup, startAngle: Double, sweep: Double): Body {
        val startRadial = s.circle.frame.x * cos(startAngle) + s.circle.frame.y * sin(startAngle)
        val revFrame = Frame(s.origin, startRadial, s.axis)
        return ctx.ended(Solids.revolve(Profile.polygon(s.poly), revFrame, s.revAxis, sweep, "${ctx.name}.chamfer", fit).orFail())
    }

    private fun trimCircleLump(on: Body, cut: CutLumps, s: CircleSetup, bounds: Pair<Double, Double>): Body? {
        val (lo, hi) = bounds
        if (hi - lo >= TWO_PI - fit.angular) return ctx.isolatedCut(on, cut.tool, cut.mine, cut.all)
        val (m2, l2) = ctx.cut(on, revolveArc(s, lo, hi - lo))
        return if (ctx.allAtEdge(l2)) m2 else ctx.isolatedCut(on, cut.tool, cut.mine, cut.all)
    }

    private fun offsetOnStraight(face: Face, mid: Vec3, t: Vec3, into: Vec3, dist: Double): Vec3? = when (val s = face.surface) {
        is Plane -> mid + into * dist
        is Cylinder -> {
            if ((s.frame.z cross t).length > fit.angular || dist >= s.radius * two - fit.linear) {
                null
            } else {
                // The distance is straight across to the edge, as on every other face, not round the cylinder.
                val theta = two * asin(dist * half / s.radius)
                val center = s.frame.origin + s.frame.z * ((mid - s.frame.origin) dot s.frame.z)
                val r0 = (mid - center).normalized()
                center + (r0 * cos(theta) + into * sin(theta)) * s.radius
            }
        }
        else -> null
    }

    private fun coaxialWith(face: Face, origin: Vec3, axis: Vec3): Boolean = when (val s = face.surface) {
        is Plane -> (s.frame.z cross axis).length <= fit.angular
        is Cylinder -> (s.frame.z cross axis).length <= fit.angular && s.frame.offAxis(origin) <= fit.linear
        is Cone -> (s.frame.z cross axis).length <= fit.angular && s.frame.offAxis(origin) <= fit.linear
        else -> false
    }

    private fun offsetOnCoaxial(face: Face, mid: Vec3, axes: Pair<Vec3, Vec3>, into: Vec3, dist: Double): Vec3? {
        val (axis, radial) = axes
        return when (face.surface) {
            is Plane, is Cylinder, is Cone -> {
                // Project into direction onto the (radial, axis) meridian plane to keep exact distance along the meridian line.
                val m = radial * (into dot radial) + axis * (into dot axis)
                if (m.length <= fit.angular) null else mid + m.normalized() * dist
            }
            else -> null
        }
    }

    private fun meridianTriangle(frame: Frame, mid: Vec3, pA: Vec3, pB: Vec3): List<Vec2>? {
        val to2 = { p: Vec3 -> frame.toLocal(p).let { Vec2(it.x, it.y) } }
        val a = to2(pA)
        val b = to2(pB)
        val m = to2(mid)
        val chord = b - a
        val len = chord.length
        if (len <= fit.linear) return null
        val dir = Vec2(chord.x / len, chord.y / len)
        val rawN = Vec2(-dir.y, dir.x)
        val cross = rawN.x * (m.x - a.x) + rawN.y * (m.y - a.y)
        if (abs(cross) <= fit.linear) return null
        val nOut = if (cross > 0.0) rawN else Vec2(-rawN.x, -rawN.y)
        // Keep all revolved triangle vertices strictly at r > 0 so the revolved tool never crosses the axis.
        val baseExt = if (ctx.convex) size else min(size * tightConcaveShare, abs(cross) * quarter).coerceAtLeast(fit.linear * four)
        val extA = if (dir.x > fit.angular) min(baseExt, (a.x - fit.linear * two) / dir.x).coerceAtLeast(0.0) else baseExt
        val extB = if (dir.x < -fit.angular) min(baseExt, (b.x - fit.linear * two) / -dir.x).coerceAtLeast(0.0) else baseExt
        val apexExt = if (nOut.x < -fit.angular) {
            min(abs(cross) + baseExt, (m.x - fit.linear * two) / -nOut.x).coerceAtLeast(fit.linear)
        } else {
            abs(cross) + baseExt
        }
        val pts = listOf(a - dir * extA, b + dir * extB, m + nOut * apexExt)
        val valid = pts.all { it.x > fit.linear }
        val area2 = (pts[1].x - pts[0].x) * (pts[2].y - pts[0].y) - (pts[1].y - pts[0].y) * (pts[2].x - pts[0].x)
        return pts.takeIf { valid }?.let { if (area2 > 0.0) it else listOf(it[1], it[0], it[2]) }
    }
}
