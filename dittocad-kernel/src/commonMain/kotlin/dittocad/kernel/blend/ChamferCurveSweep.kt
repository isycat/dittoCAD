package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.runOnPastBorders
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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt

internal class ChamferCurveSweep(private val ctx: CarriedChamferContext) {
    private val fit = ctx.fit
    private val size = ctx.size
    private val half = 0.5
    private val quarter = 0.25
    private val two = 2.0
    private val four = 4.0
    private val ten = 10.0
    private val twenty = 20.0
    private val tightConcaveShare = 0.05
    private val tightConvexShare = 0.1
    private val bevelConvexShare = 0.15
    private val newtonSteps = 8
    private val bevelSamples = 8
    private val stepMin = 1e-6
    private val stepMax = 1e-3
    private val innerChecks = listOf(0.25, 0.5, 0.75)
    private val fullChecks = listOf(0.25, 0.5, 0.75, 1.0)
    private val linearKnots = listOf(0.0, 0.0, 1.0, 1.0)

    private class CurveSpan(
        val from: Double,
        val to: Double,
        val verts: Pair<Vertex, Vertex>,
        val speeds: Triple<Double, Double, Double>,
    ) {
        val span: Double get() = to - from
        val startV: Vertex get() = verts.first
        val endV: Vertex get() = verts.second
        val speedStart: Double get() = speeds.first
        val speedEnd: Double get() = speeds.second
        val speedMid: Double get() = speeds.third
    }

    private class CarryEnd(val free: Boolean, val stopped: Boolean, val vertex: Vertex, val speed: Double, val span: Double)

    private class RunAttempt(val made: Body, val pastLow: Boolean, val pastHigh: Boolean)

    private class SweepJob(
        val curve: Curve,
        val sp: CurveSpan,
        val buildWedge: (Double, Double) -> Body?,
        val freeLow: Boolean,
        val freeHigh: Boolean,
    )

    private class CutLumps(val tool: Body, val mine: List<Body>, val all: List<Body>)

    private fun openSpan(curve: Curve): CurveSpan? {
        if (ctx.edge.isClosed) return null
        val from = min(ctx.edge.start, ctx.edge.end)
        val to = max(ctx.edge.start, ctx.edge.end)
        val span = to - from
        val speedMid = curve.derivative((from + to) * half).length
        val speedStart = curve.derivative(from).length
        val speedEnd = curve.derivative(to).length
        val valid = span > 0.0 && span * speedMid > fit.linear && speedStart * span > fit.linear && speedEnd * span > fit.linear
        if (!valid) return null
        val reversed = ctx.edge.start > ctx.edge.end
        val startV = if (reversed) ctx.edge.endVertex else ctx.edge.startVertex
        val endV = if (reversed) ctx.edge.startVertex else ctx.edge.endVertex
        return CurveSpan(from, to, startV to endV, Triple(speedStart, speedEnd, speedMid))
    }

    /** General swept 3-rail ruled BSplineSurface chamfer wedge for any open or closed curve between two smooth surfaces. */
    fun applyGeneralCurve(on: Body, curve: Curve): Body? {
        if (ctx.edge.isClosed) return applyClosedCurve(on, curve)
        val sp = openSpan(curve) ?: return null
        val buildWedge = generalWedgeBuilder(curve, sp) ?: return null
        val job = SweepJob(curve, sp, buildWedge, sp.startV !in ctx.joints, sp.endV !in ctx.joints)
        val tryRun = { stopLow: Boolean, stopHigh: Boolean, carryConcave: Boolean ->
            outcomeOf { runGeneralMode(on, job, stopLow to stopHigh, carryConcave) }.orNull()
        }
        val firstTry = tryRun(false, false, false)
        val chosen = cleanOf(firstTry)
            ?: cleanOf(tryRun(firstTry?.pastLow ?: true, firstTry?.pastHigh ?: true, false))
            ?: cleanOf(tryRun(true, true, false))
            ?: if (!ctx.convex) cleanOf(tryRun(false, false, true)) else null
        val farOn = { outcomeOf { runGeneralMode(on, job, false to false, carryFreeConcave = false, cornersFarOn = true) }.orNull() }
        // A bend swept soundly round is nearer its chamfer than the flat bevel left to try, though a sharp corner lies far on.
        return chosen ?: applyTightGeneralCurve(on, curve, sp) ?: cleanOf(if (curve is Line) null else farOn())
    }

    private fun applyClosedCurve(on: Body, curve: Curve): Body? {
        val from = min(ctx.edge.start, ctx.edge.end)
        val to = max(ctx.edge.start, ctx.edge.end)
        val span = to - from
        val mid = (from + to) * half
        val speedMid = curve.derivative(mid).length
        if (span <= 0.0 || span * speedMid <= fit.linear) return null
        return listOf(true, false).firstNotNullOfOrNull { tight ->
            outcomeOf { buildClosedRing(curve, from..to, speedMid, tight)?.let { cutSingleOrIsolated(on, it) } }.orNull()
        }
    }

    private fun buildClosedRing(curve: Curve, range: ClosedFloatingPointRange<Double>, speedMid: Double, tight: Boolean): Body? {
        val from = range.start
        val to = range.endInclusive
        val span = to - from
        val mid = (from + to) * half
        val midSec = chamferSection(curve, span, mid, tight) ?: return null
        if (innerChecks.any { chamferSection(curve, span, from + span * it, tight) == null } ||
            chamferSection(curve, span, from, tight) == null
        ) {
            return null
        }
        val flipOrder = (((midSec.second - midSec.first) cross (midSec.third - midSec.first)) dot curve.derivative(mid)) < 0.0
        val order = { s: Triple<Vec3, Vec3, Vec3> -> if (flipOrder) Triple(s.second, s.first, s.third) else s }
        val wrap = { t: Double -> from + (((t - from) % span) + span) % span }
        val evalAt = { t: Double -> order(chamferSection(curve, span, wrap(t), tight) ?: midSec) }
        val h = span * sqrt(fit.linear / max(span * speedMid, 1.0)).coerceIn(stepMin, stepMax)
        val derivAt = { t: Double, pick: (Triple<Vec3, Vec3, Vec3>) -> Vec3 ->
            (pick(evalAt(t + h)) - pick(evalAt(t - h))) / (two * h)
        }
        val railsA = fitThreeRails(from, mid, emptyList(), evalAt, derivAt)
        val railsB = fitThreeRails(mid, to, emptyList(), evalAt, derivAt)
        return closedRingBody(from, mid, to, railsA, railsB)
    }

    private fun closedRingBody(from: Double, mid: Double, to: Double, railsA: List<BSplineCurve>, railsB: List<BSplineCurve>): Body? {
        val v0 = railsA.map { Vertex(it.point(from)) }
        val v1 = railsA.map { Vertex(it.point(mid)) }
        val seam0 = triangleEdges(v0)
        val seam1 = triangleEdges(v1)
        val edgesA = (0..2).map { i -> Edge(railsA[i], from, mid, v0[i], v1[i]) }
        val edgesB = (0..2).map { i -> Edge(railsB[i], mid, to, v1[i], v0[i]) }
        val midA = (from + mid) * half
        val midB = (mid + to) * half
        val ring = Body(
            listOf(
                ruledPrismSide(railsA[0], railsA[1], listOf(edgesA[0], edgesA[1], seam0[0], seam1[0]), midA, "faceA"),
                ruledPrismSide(railsA[1], railsA[2], listOf(edgesA[1], edgesA[2], seam0[1], seam1[1]), midA, "side1A"),
                ruledPrismSide(railsA[2], railsA[0], listOf(edgesA[2], edgesA[0], seam0[2], seam1[2]), midA, "side2A"),
                ruledPrismSide(railsB[0], railsB[1], listOf(edgesB[0], edgesB[1], seam1[0], seam0[0]), midB, "faceB"),
                ruledPrismSide(railsB[1], railsB[2], listOf(edgesB[1], edgesB[2], seam1[1], seam0[1]), midB, "side1B"),
                ruledPrismSide(railsB[2], railsB[0], listOf(edgesB[2], edgesB[0], seam1[2], seam0[2]), midB, "side2B"),
            ),
        )
        return ring.takeIf { BodyCheck.findings(it, fit).isEmpty() }
    }

    private fun cleanOf(attempt: RunAttempt?): Body? = attempt?.takeIf { !it.pastLow && !it.pastHigh }?.made?.takeIf(ctx::leavesNoWall)

    /**
     * The wedge of [job] taken off [on]; past an end where a corner of what goes lies further on than its size. With
     * [cornersFarOn] a corner past the end of a curve that stops is read at that end, so a sharp one does not count.
     */
    private fun runGeneralMode(
        on: Body,
        job: SweepJob,
        stops: Pair<Boolean, Boolean>,
        carryFreeConcave: Boolean,
        cornersFarOn: Boolean = false,
    ): RunAttempt? {
        val sp = job.sp
        val low = sp.from - generalCarryStep(CarryEnd(job.freeLow, stops.first, sp.startV, sp.speedStart, sp.span), carryFreeConcave)
        val high = sp.to + generalCarryStep(CarryEnd(job.freeHigh, stops.second, sp.endV, sp.speedEnd, sp.span), carryFreeConcave)
        val tool = job.buildWedge(low, high)?.let(ctx::ended) ?: return null
        val (made, lumps) = ctx.cut(on, tool)
        val mine = lumps.filter(ctx::holdsEdge)
        if (mine.isEmpty() && lumps.isNotEmpty()) return null
        val ps = sampleParams(job.curve, sp, mine, pastEnds = !cornersFarOn)
        val slack = size + max(fit.linear, ctx.body.fit)
        val pastLow = job.freeLow && !stops.first && ps.any { it < sp.from - slack / sp.speedStart }
        val pastHigh = job.freeHigh && !stops.second && ps.any { it > sp.to + slack / sp.speedEnd }
        val done = if (mine.size == lumps.size || pastLow || pastHigh) {
            made
        } else {
            trimGeneralLump(on, job, CutLumps(tool, mine, lumps), low..high, ps)
        }
        return done?.takeIf { pastLow || pastHigh || BodyCheck.findingsSince(it, listOf(on), fit).isEmpty() }
            ?.let { RunAttempt(it, pastLow, pastHigh) }
    }

    /** Where along [curve] each corner of [lumps] lies: with [pastEnds], past the end of a curve that stops, as far on along its tangent there. */
    private fun sampleParams(curve: Curve, sp: CurveSpan, lumps: List<Body>, pastEnds: Boolean): List<Double> {
        val midT = (sp.from + sp.to) * half
        val period = curve.period
        return lumps.flatMap { it.vertices }.map { v ->
            val a = if (pastEnds) curve.parameterRunOn(v.position) else curve.parameter(v.position)
            if (period != null) a + period * round((midT - a) / period) else a
        }
    }

    private fun trimGeneralLump(
        on: Body,
        job: SweepJob,
        cut: CutLumps,
        bounds: ClosedFloatingPointRange<Double>,
        ps: List<Double>,
    ): Body? {
        val lo = max(bounds.start, ps.min() - size / job.sp.speedStart)
        val hi = min(bounds.endInclusive, ps.max() + size / job.sp.speedEnd)
        return job.buildWedge(lo, hi)?.let(ctx::ended)?.let { trimmed ->
            val (m2, l2) = ctx.cut(on, trimmed)
            if (l2.all(ctx::holdsEdge)) m2 else null
        } ?: ctx.isolatedCut(on, cut.tool, cut.mine, cut.all)
    }

    private fun generalCarryStep(end: CarryEnd, carryFreeConcave: Boolean): Double {
        val wallHere = ctx.walls.any { abs(it.surface.signedDistance(end.vertex.position)) <= max(fit.linear, ctx.body.fit) * four }
        return when {
            !end.free || end.stopped -> 0.0
            ctx.convex -> max(size * two / end.speed, end.span * quarter)
            wallHere -> size / end.speed
            carryFreeConcave -> min(size / end.speed, end.span * quarter)
            else -> 0.0
        }
    }

    private fun generalWedgeBuilder(curve: Curve, sp: CurveSpan, ease: JointEase? = easeOf(curve, sp)): ((Double, Double) -> Body?)? {
        val startSec = chamferSection(curve, sp.span, sp.from, tight = false, ease) ?: return null
        val endSec = chamferSection(curve, sp.span, sp.to, tight = false, ease) ?: return null
        val midSec = chamferSection(curve, sp.span, (sp.from + sp.to) * half, tight = false, ease) ?: return null
        if (innerChecks.any { chamferSection(curve, sp.span, sp.from + sp.span * it, tight = false, ease) == null }) return null
        val midDeriv = curve.derivative((sp.from + sp.to) * half)
        val flipOrder = (((midSec.second - midSec.first) cross (midSec.third - midSec.first)) dot midDeriv) < 0.0
        val order = { s: Triple<Vec3, Vec3, Vec3> -> if (flipOrder) Triple(s.second, s.first, s.third) else s }
        val s0 = order(startSec)
        val s1 = order(endSec)
        val tangentStart = curve.derivative(sp.from)
        val tangentEnd = curve.derivative(sp.to)
        val evalAt = { t: Double ->
            when {
                t <= sp.from -> (tangentStart * (t - sp.from)).let { d -> Triple(s0.first + d, s0.second + d, s0.third + d) }
                t >= sp.to -> (tangentEnd * (t - sp.to)).let { d -> Triple(s1.first + d, s1.second + d, s1.third + d) }
                else -> order(chamferSection(curve, sp.span, t, tight = false, ease) ?: startSec)
            }
        }
        val h = sp.span * sqrt(fit.linear / max(sp.span * sp.speedMid, 1.0)).coerceIn(stepMin, stepMax)
        val derivAt = { t: Double, pick: (Triple<Vec3, Vec3, Vec3>) -> Vec3 ->
            when {
                t < sp.from -> tangentStart
                t > sp.to -> tangentEnd
                else -> {
                    val a = max(sp.from, t - h)
                    val b = min(sp.to, t + h)
                    (pick(evalAt(b)) - pick(evalAt(a))) / (b - a)
                }
            }
        }
        return { low, high ->
            val breaks = listOf(sp.from, sp.to).filter { it > low && it < high }
            val rails = fitThreeRails(low, high, breaks, evalAt, derivAt)
            buildRuledWedge(low, high, rails)
        }
    }

    private fun fitThreeRails(
        low: Double,
        high: Double,
        breaks: List<Double>,
        evalAt: (Double) -> Triple<Vec3, Vec3, Vec3>,
        derivAt: (Double, (Triple<Vec3, Vec3, Vec3>) -> Vec3) -> Vec3,
    ): List<BSplineCurve> = hermitesThrough(
        listOf(
            { t: Double -> evalAt(t).first } to { t: Double -> derivAt(t) { it.first } },
            { t: Double -> evalAt(t).second } to { t: Double -> derivAt(t) { it.second } },
            { t: Double -> evalAt(t).third } to { t: Double -> derivAt(t) { it.third } },
        ),
        low,
        high,
        fit.linear,
        breaks,
    )

    /** Tight-overhang stopped chamfer wedge for narrow teeth/knurls where a full-size overhang grazes adjacent teeth. */
    private fun applyTightGeneralCurve(on: Body, curve: Curve, sp: CurveSpan, ease: JointEase? = easeOf(curve, sp)): Body? {
        val midSec = chamferSection(curve, sp.span, (sp.from + sp.to) * half, tight = true, ease) ?: return null
        val rawStart = chamferSection(curve, sp.span, sp.from, tight = true, ease) ?: return null
        if (fullChecks.any { chamferSection(curve, sp.span, sp.from + sp.span * it, tight = true, ease) == null }) return null
        val midDeriv = curve.derivative((sp.from + sp.to) * half)
        val flipOrder = (((midSec.second - midSec.first) cross (midSec.third - midSec.first)) dot midDeriv) < 0.0
        val order = { s: Triple<Vec3, Vec3, Vec3> -> if (flipOrder) Triple(s.second, s.first, s.third) else s }
        val startSec = order(rawStart)
        val h = sp.span * sqrt(fit.linear / max(sp.span * sp.speedMid, 1.0)).coerceIn(stepMin, stepMax)
        val evalAt = { t: Double -> order(chamferSection(curve, sp.span, t, tight = true, ease) ?: startSec) }
        val derivAt = { t: Double, pick: (Triple<Vec3, Vec3, Vec3>) -> Vec3 ->
            val a = max(sp.from, t - h)
            val b = min(sp.to, t + h)
            (pick(evalAt(b)) - pick(evalAt(a))) / (b - a)
        }
        val wedge = buildRuledWedge(sp.from, sp.to, fitThreeRails(sp.from, sp.to, emptyList(), evalAt, derivAt)) ?: return null
        return outcomeOf { cutSingleOrIsolated(on, wedge) }.orNull()
    }

    private fun cutSingleOrIsolated(on: Body, wedge: Body): Body? {
        val clipped = ctx.ended(wedge)
        val (made, lumps) = ctx.cut(on, clipped)
        val mine = lumps.filter(ctx::holdsEdge)
        return when {
            mine.isEmpty() -> null
            mine.size == lumps.size -> made
            else -> ctx.isolatedCut(on, clipped, mine, lumps)
        }?.takeIf(ctx::leavesNoWall)
    }

    /**
     * Planar midpoint bevel prism for tight-curvature edges (such as knurl grooves or narrow teeth where the curve's
     * radius is smaller than the chamfer size so sweeping a normal section folds over itself).
     */
    fun applyPlanarBevel(on: Body, curve: Curve): Body? {
        if (ctx.edge.isClosed) return null
        val from = min(ctx.edge.start, ctx.edge.end)
        val to = max(ctx.edge.start, ctx.edge.end)
        val span = to - from
        val midT = (from + to) * half
        val mid = curve.point(midT)
        val rawT = curve.derivative(midT)
        if (span <= 0.0 || span * rawT.length <= fit.linear) return null
        val travel = rawT.normalized()
        val intoA = (ctx.first.normalAt(mid) cross travel).takeIf { it.length > fit.angular }?.normalized()
        val intoB = (travel cross ctx.second.normalAt(mid)).takeIf { it.length > fit.angular }?.normalized()
        return if (intoA == null || intoB == null) {
            null
        } else {
            val pA = mid + intoA * ctx.d1
            val pB = mid + intoB * ctx.d2
            val zs = (0..bevelSamples).map { i -> (curve.point(from + span * i / bevelSamples.toDouble()) - mid) dot travel }
            tryBevelOptions(on, Frame.fromZ(mid, travel), mid to travel, pA to pB, zs.min() to zs.max())
                .takeIf { pA.distanceTo(pB) > fit.linear }
        }
    }

    private fun tryBevelOptions(
        on: Body,
        frame: Frame,
        originDir: Pair<Vec3, Vec3>,
        contacts: Pair<Vec3, Vec3>,
        zRange: Pair<Double, Double>,
    ): Body? {
        val (mid, travel) = originDir
        val (pA, pB) = contacts
        val (zMin, zMax) = zRange
        val zSpan = max(zMax - zMin, fit.linear * ten)
        val carry = max(size * two, zSpan * half)
        val extOptions = if (ctx.convex) {
            listOf(size, max(size * bevelConvexShare, fit.linear * four))
        } else {
            listOf(min(size * tightConcaveShare, fit.linear * twenty).coerceAtLeast(fit.linear * four))
        }
        val endModes = if (ctx.convex) {
            listOf(false to false, true to true, false to true, true to false)
        } else {
            listOf(true to true)
        }
        return extOptions.firstNotNullOfOrNull { ext ->
            val poly = sectionTriangle(frame, mid, pA, pB, ext) ?: return@firstNotNullOfOrNull null
            endModes.firstNotNullOfOrNull { (stopLow, stopHigh) ->
                val lo = zMin - bevelPad(stopLow, carry)
                val hi = zMax + bevelPad(stopHigh, carry)
                if (hi - lo <= fit.linear) return@firstNotNullOfOrNull null
                outcomeOf {
                    val toolFrame = Frame(mid + travel * lo, frame.x, frame.y)
                    val wedge = Solids.extrude(Profile.polygon(poly), toolFrame, hi - lo, "${ctx.name}.chamfer", fit).orFail()
                    cutSingleOrIsolated(on, wedge)
                }.orNull()
            }
        }
    }

    private fun bevelPad(stopped: Boolean, carry: Double): Double = when {
        !stopped -> carry
        ctx.walls.isEmpty() -> 0.0
        else -> size * quarter
    }

    /**
     * How the sections of [sp] are eased onto the sections its ends share with the picked edges they meet there
     * ([ChamferAsk.across]); null where neither end meets one.
     */
    private fun easeOf(curve: Curve, sp: CurveSpan): JointEase? {
        val ends = listOf(sp.from to sp.startV, sp.to to sp.endV).map { (t, vertex) ->
            vertex.takeIf { it in ctx.joints }?.let(ctx.ask::across)?.let { across ->
                val tangent = curve.derivative(t).normalized()
                (vertex.position - curve.point(t)) to ((if ((across dot tangent) < 0.0) -across else across) - tangent)
            }
        }
        return JointEase(sp.from, sp.to, ends[0], ends[1]).takeIf { ends.any { it != null } }
    }

    private fun chamferSection(curve: Curve, span: Double, t: Double, tight: Boolean, ease: JointEase? = null): Triple<Vec3, Vec3, Vec3>? {
        val rawT = curve.derivative(t)
        if (rawT.length * span <= fit.linear) return null
        val p = ease?.point(t, curve.point(t)) ?: curve.point(t)
        val travel = ease?.travel(t, rawT.normalized()) ?: rawT.normalized()
        val intoA = (ctx.first.normalAt(p) cross travel).takeIf { it.length > fit.angular }?.normalized()
        val intoB = (travel cross ctx.second.normalAt(p)).takeIf { it.length > fit.angular }?.normalized()
        return if (intoA == null || intoB == null) {
            null
        } else {
            val pA = offsetOnSurface(ctx.first, p, travel, intoA, ctx.d1)
            val pB = offsetOnSurface(ctx.second, p, travel, intoB, ctx.d2)
            chamferTriangle3D(p, pA, pB, tight)
        }
    }

    private fun chamferTriangle3D(p: Vec3, pA: Vec3, pB: Vec3, tight: Boolean): Triple<Vec3, Vec3, Vec3>? {
        val chord = pB - pA
        val len = chord.length
        if (len <= fit.linear) return null
        val dir = chord / len
        val toCorner = p - pA
        val perp = toCorner - dir * (toCorner dot dir)
        val depth = perp.length
        if (depth <= fit.linear) return null
        val nOut = perp / depth
        val ext = when {
            !ctx.convex -> min(size * tightConcaveShare, depth * quarter).coerceAtLeast(fit.linear * four)
            tight -> max(size * tightConvexShare, fit.linear * four)
            else -> size
        }
        return Triple(pA - dir * ext, pB + dir * ext, p + nOut * (depth + ext))
    }

    /**
     * Point on [face]'s surface, run on past its borders ([ranOn]), at exact distance [dist] from [p] along [into] in the
     * plane normal to [travel].
     */
    internal fun offsetOnSurface(face: Face, p: Vec3, travel: Vec3, into: Vec3, dist: Double): Vec3 {
        val fallback = p + into * dist
        if (face.surface is Plane) return fallback
        val surface = ranOn(face, dist)
        val solved = iterateNewtonOffset(surface, fallback, p, travel, dist) ?: return fallback
        val errS = surface.point(surface.parameters(solved)).distanceTo(solved)
        val errT = abs((solved - p) dot travel)
        val errD = abs(solved.distanceTo(p) - dist)
        val limit = fit.linear * four
        return solved.takeIf { errS <= limit && errT <= limit && errD <= limit } ?: fallback
    }

    /**
     * [face]'s surface, a B-spline run on past its borders ([runOnPastBorders]) as far as a point [dist] from its edge
     * can lie past them: where the face is narrower than the chamfer's distance, the point is found on the surface carried
     * on, as at every other point along the edge, and not on a straight line from the edge, a step between the two that the
     * rails' fit would follow down to the smallest spans.
     */
    private fun ranOn(face: Face, dist: Double): Surface =
        (face.surface as? BSplineSurface)?.runOnPastBorders(dist * two, fit) ?: face.surface

    private fun iterateNewtonOffset(surface: Surface, seed: Vec3, p: Vec3, travel: Vec3, dist: Double): Vec3? {
        var q = seed
        repeat(newtonSteps) {
            val next = newtonOffsetStep(surface, q, p, travel, dist) ?: return null
            if (next.second) return next.first
            q = next.first
        }
        return q
    }

    private fun newtonOffsetStep(surface: Surface, q: Vec3, p: Vec3, travel: Vec3, dist: Double): Pair<Vec3, Boolean>? {
        val uv = surface.parameters(q)
        val ns = surface.normal(uv)
        val f1 = (q - surface.point(uv)) dot ns
        val f2 = (q - p) dot travel
        val diff = q - p
        val r = diff.length
        if (r <= fit.linear) return null
        val u = diff / r
        val f3 = r - dist
        val c1 = travel cross u
        val det = ns dot c1
        return when {
            abs(f1) <= fit.linear && abs(f2) <= fit.linear && abs(f3) <= fit.linear -> q to true
            abs(det) <= fit.angular -> null
            else -> (q - (c1 * f1 + (u cross ns) * f2 + (ns cross travel) * f3) / det) to false
        }
    }

    private fun ruledPrismSide(ca: BSplineCurve, cb: BSplineCurve, edges: List<Edge>, midU: Double, tag: String): Face {
        val (ea, eb, capA, capB) = edges
        val net = ca.points.zip(cb.points) { p, q -> listOf(p, q) }
        val surf = BSplineSurface(ca.degree, 1, ca.knots, linearKnots, net)
        // u runs low->high, v runs ca->cb. Triangle (v0, v1, v2) has (v1-v0) x (v2-v0) along +u, so outward normal is dv x du.
        val orientedLoop = Loop(listOf(Coedge(capA, true), Coedge(eb, true), Coedge(capB, false), Coedge(ea, false)))
        val du = (ca.derivative(midU) + cb.derivative(midU)) * half
        val dv = cb.point(midU) - ca.point(midU)
        val fwd = (surf.normal(Vec2(midU, half)) dot (dv cross du)) > 0.0
        val faceName = FaceName("${ctx.name}.chamfer.$tag")
        return Face(surf, fwd, listOf(orientedLoop), faceName, setOf(faceName))
    }

    private fun buildRuledWedge(low: Double, high: Double, rails: List<BSplineCurve>): Body? {
        val (r0, r1, r2) = rails
        val lowVerts = listOf(Vertex(r0.point(low)), Vertex(r1.point(low)), Vertex(r2.point(low)))
        val highVerts = listOf(Vertex(r0.point(high)), Vertex(r1.point(high)), Vertex(r2.point(high)))
        val sideEdges = listOf(
            Edge(r0, low, high, lowVerts[0], highVerts[0]),
            Edge(r1, low, high, lowVerts[1], highVerts[1]),
            Edge(r2, low, high, lowVerts[2], highVerts[2]),
        )
        val lowEdges = triangleEdges(lowVerts)
        val highEdges = triangleEdges(highVerts)
        val midU = (low + high) * half
        val nLow = ((lowVerts[1].position - lowVerts[0].position) cross (lowVerts[2].position - lowVerts[0].position)).normalized()
        val nHigh = ((highVerts[1].position - highVerts[0].position) cross (highVerts[2].position - highVerts[0].position)).normalized()
        val lowCap = capFace(lowVerts[0].position, -nLow, Loop(lowEdges.map { Coedge(it, true) }).reversed(), "low")
        val highCap = capFace(highVerts[0].position, nHigh, Loop(highEdges.map { Coedge(it, true) }), "high")
        val wedge = Body(
            listOf(
                lowCap,
                highCap,
                ruledPrismSide(r0, r1, listOf(sideEdges[0], sideEdges[1], lowEdges[0], highEdges[0]), midU, "face"),
                ruledPrismSide(r1, r2, listOf(sideEdges[1], sideEdges[2], lowEdges[1], highEdges[1]), midU, "side1"),
                ruledPrismSide(r2, r0, listOf(sideEdges[2], sideEdges[0], lowEdges[2], highEdges[2]), midU, "side2"),
            ),
        )
        return wedge.takeIf { BodyCheck.findings(it, fit).isEmpty() }
    }

    private fun triangleEdges(verts: List<Vertex>): List<Edge> = listOf(
        lineSegment(verts[0], verts[1]),
        lineSegment(verts[1], verts[2]),
        lineSegment(verts[2], verts[0]),
    )

    private fun lineSegment(a: Vertex, b: Vertex): Edge {
        val d = b.position - a.position
        return Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b)
    }

    private fun capFace(origin: Vec3, normal: Vec3, loop: Loop, tag: String): Face {
        val faceName = FaceName("${ctx.name}.chamfer.$tag")
        return Face(Plane(Frame.fromZ(origin, normal)), true, listOf(loop), faceName, setOf(faceName))
    }

    fun sectionTriangle(frame: Frame, mid: Vec3, pA: Vec3, pB: Vec3, extOverride: Double? = null): List<Vec2>? {
        val to2 = { p: Vec3 -> frame.toLocal(p).let { Vec2(it.x, it.y) } }
        val a = to2(pA)
        val b = to2(pB)
        val m = to2(mid)
        val chord = b - a
        val len = chord.length
        if (len <= fit.linear) return null
        val dir = Vec2(chord.x / len, chord.y / len)
        // Chamfer normal pointing toward the removed corner (convex) or into the solid (concave).
        val rawN = Vec2(-dir.y, dir.x)
        val toCorner = m - a
        val cross = rawN.x * toCorner.x + rawN.y * toCorner.y
        if (abs(cross) <= fit.linear) return null
        val nOut = if (cross > 0.0) rawN else Vec2(-rawN.x, -rawN.y)
        val ext = extOverride ?: if (ctx.convex) {
            size
        } else {
            min(size * tightConcaveShare, abs(cross) * quarter).coerceAtLeast(fit.linear * four)
        }
        val pts = listOf(a - dir * ext, b + dir * ext, m + nOut * (abs(cross) + ext))
        val area2 = (pts[1].x - pts[0].x) * (pts[2].y - pts[0].y) - (pts[1].y - pts[0].y) * (pts[2].x - pts[0].x)
        return if (area2 > 0.0) pts else listOf(pts[1], pts[0], pts[2])
    }
}

/** Where along this curve [point] lies: past the end of a curve that stops, as far on along its tangent there. */
internal fun Curve.parameterRunOn(point: Vec3): Double {
    val foot = parameter(point)
    val along = derivative(foot)
    return foot + ((point - this.point(foot)) dot along) / (along dot along)
}

/**
 * The sections of a span from [from] to [to] moved onto those its ends share with the edges they meet ([low], [high]: how
 * far the shared section's point and way lie from the curve's own there), each move falling off evenly to nothing at
 * the span's other end: the shared section is met with no step, and the curve's own sections are kept between.
 */
private class JointEase(val from: Double, val to: Double, val low: Pair<Vec3, Vec3>?, val high: Pair<Vec3, Vec3>?) {
    private fun weights(t: Double): Pair<Double, Double> = ((t - from) / (to - from)).coerceIn(0.0, 1.0).let { (1.0 - it) to it }

    private fun moved(t: Double, own: Vec3, by: (Pair<Vec3, Vec3>) -> Vec3): Vec3 = weights(t).let { (atLow, atHigh) ->
        own + (low?.let(by)?.let { it * atLow } ?: Vec3.ZERO) + (high?.let(by)?.let { it * atHigh } ?: Vec3.ZERO)
    }

    fun point(t: Double, own: Vec3): Vec3 = moved(t, own) { it.first }

    fun travel(t: Double, own: Vec3): Vec3 = moved(t, own) { it.second }.normalized()
}
