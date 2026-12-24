package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.hermitesThrough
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
    private val bevelSamples = 8
    private val innerChecks = listOf(0.25, 0.5, 0.75)
    private val fullChecks = listOf(0.25, 0.5, 0.75, 1.0)
    private val linearKnots = listOf(0.0, 0.0, 1.0, 1.0)

    private val turns = EdgeTurns(ctx)
    private val setback = Setback(fit)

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
        val freeLow: Boolean,
        val freeHigh: Boolean,
        private val cutWith: (Double, Double) -> WedgeCut?,
    ) {
        private val cuts = LinkedHashMap<Pair<Double, Double>, Outcome<WedgeCut?>>()

        /** What the wedge from [low] to [high] cuts, cut once: several ways of ending it may come to the same length. */
        fun cut(low: Double, high: Double): WedgeCut? = cuts.getOrPut(low to high) { outcomeOf { cutWith(low, high) } }.orFail()
    }

    /** What is [made] by cutting with [tool], the [lumps] that went, and whether it is [sound]. */
    private class WedgeCut(val tool: Body, val made: Body, val lumps: List<Body>, sound: (Body) -> Boolean) {
        val sound: Boolean by lazy { sound(made) }
    }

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
        // The last edge of a run hides no end left standing, as one alone does: where it runs on, it is run out first.
        return if (ctx.joints.isNotEmpty() && ctx.runsOnAtAnEnd) {
            runOut(on, curve, sp) ?: applyOpenCurve(on, curve, sp)
        } else {
            applyOpenCurve(on, curve, sp) ?: runOut(on, curve, sp)
        }
    }

    private fun applyOpenCurve(on: Body, curve: Curve, sp: CurveSpan): Body? {
        val buildWedge = generalWedgeBuilder(curve, sp) ?: return null
        val job = sweepJob(on, curve, sp, buildWedge)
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

    private fun sweepJob(on: Body, curve: Curve, sp: CurveSpan, buildWedge: (Double, Double) -> Body?): SweepJob {
        val sound = { made: Body -> BodyCheck.wholeSince(made, listOf(on), fit) }
        return SweepJob(curve, sp, ctx.isFree(sp.startV), ctx.isFree(sp.endV)) { low, high ->
            buildWedge(low, high)?.let(ctx::ended)?.let { tool ->
                val (made, lumps) = ctx.cut(on, tool)
                WedgeCut(tool, made, lumps, sound)
            }
        }
    }

    /**
     * The wedge taken off where the edge runs on smoothly into one not picked: past such an end it follows the line the two
     * surfaces go on to share, or keeps bending as the edge does there, and the next edge bends otherwise, so what it takes
     * narrows to nothing beside that edge.
     */
    private fun runOut(on: Body, curve: Curve, sp: CurveSpan): Body? {
        if (ctx.isPartOfAnEdge) return null
        val ends = listOf(sp.from to sp.startV, sp.to to sp.endV).map { (at, end) ->
            ctx.nextFrom(end)?.let { next -> turns.leaving(turns.at(curve, at, sp.from, sp.to), next, end) ?: return null }
        }
        if (ends.all { it == null }) return null
        val steps = { bend: Bend?, end: Vertex, speed: Double ->
            bend?.let { it.reaches.map { by -> by / speed } }
                ?: listOf(generalCarryStep(CarryEnd(end !in ctx.joints, false, end, speed, sp.span), false))
        }
        val lows = steps(ends[0], sp.startV, sp.speedStart).map { sp.from - it }
        val highs = steps(ends[1], sp.endV, sp.speedEnd).map { sp.to + it }
        // A wedge standing its whole size out of the edge folds over itself inside a round tighter than that, and one that
        // folds is no solid a wall could end: longer, it folds as well.
        val rails = listOf(false, true).mapNotNull { generalRails(curve, sp, past = PastEnds(ends[0] to ends[1]), tight = it) }
            .filter { ctx.walls.isEmpty() || it(lows.first(), highs.first())?.let(::foldsOver) == false }
        return firstWhole(on, lows, highs, rails)
    }

    /** [on] cut by the first wedge along [rails], from one of [lows] to one of [highs], that leaves a whole solid. */
    private fun firstWhole(
        on: Body,
        lows: List<Double>,
        highs: List<Double>,
        rails: List<(Double, Double) -> List<BSplineCurve>?>,
    ): Body? {
        // The lengths that left their own end standing as a wall: they leave it however far the wedge goes the other way.
        val short = LinkedHashSet<Double>()
        return highs.flatMap { high -> lows.map { it to high } }.firstNotNullOfOrNull { (low, high) ->
            val wedge = if (low in short || high in short) {
                null
            } else {
                rails.firstNotNullOfOrNull { along -> along(low, high)?.let { buildRuledWedge(low, high, it) } }
            }
            val made = wedge?.let { outcomeOf { cutAlone(on, it) }.orNull() }
            if (made?.keepsEnd("low") == true) short += low
            if (made?.keepsEnd("high") == true) short += high
            made?.takeIf { ctx.leavesNoWall(it) && BodyCheck.wholeSince(it, listOf(on), fit) }
        }
    }

    /** Whether the flat end [tag] of the wedge is left standing on this body. */
    private fun Body.keepsEnd(tag: String): Boolean = faces.any { ctx.ask.isWall(it) && FaceName("${ctx.name}.chamfer.$tag") in it.origins }

    /** [on], chamfered along the edge from its end [start] to [until], with the chamfer run out past [start], where it ends in a wall. */
    fun runOutPast(on: Body, start: Vertex, until: Double): Body? {
        val curve = ctx.edge.curve
        val sp = openSpan(curve) ?: return null
        val low = start === sp.startV
        val at = if (low) sp.from else sp.to
        val bend = ctx.nextFrom(start)?.let { turns.leaving(turns.at(curve, at, sp.from, sp.to), it, start) }
        val kept = CurveSpan(min(at, until), max(at, until), sp.verts, sp.speeds)
        val rails = bend?.let { generalRails(curve, kept, null, PastEnds(if (low) it to null else null to it)) } ?: return null
        return bend.reaches.map { it / curve.derivative(at).length }.firstNotNullOfOrNull { by ->
            val (from, to) = if (low) at - by to at else at to at + by
            val cut = rails(from, to)?.let { buildRuledWedge(from, to, it) }?.let { outcomeOf { ctx.cut(on, ctx.ended(it)) }.orNull() }
            cut?.takeIf { it.second.size == 1 }?.first?.takeIf {
                ctx.leavesNoWall(it) && BodyCheck.wholeSince(it, listOf(on), fit)
            }
        }
    }

    /** The wedge taken off on along the line the two faces' surfaces go on to share past a kink ([KinkedEnds]). */
    fun pastKinks(on: Body): Body? {
        if (ctx.kinkedEnds.isEmpty) return null
        val curve = ctx.edge.curve
        val sp = openSpan(curve) ?: return null
        val past = listOf(sp.startV to sp.speedStart, sp.endV to sp.speedEnd).map { (end, speed) ->
            (ctx.kinkedEnds.reachAt(end) ?: if (ctx.isFree(end)) size * two else 0.0) / speed
        }
        val bends = listOf(sp.from to sp.startV, sp.to to sp.endV).map { (at, end) ->
            if (ctx.kinkedEnds.reachAt(end) == null) null else Bend.onwards(turns.at(curve, at, sp.from, sp.to))
        }
        val rails = generalRails(curve, sp, past = PastEnds(bends[0] to bends[1]))
        val (low, high) = sp.from - past[0] to sp.to + past[1]
        val wedge = rails?.invoke(low, high)?.let { buildRuledWedge(low, high, it) } ?: return null
        return outcomeOf { cutSingleOrIsolated(on, ctx.kinkedEnds.kept(wedge))?.let(ctx.kinkedEnds::named) }.orNull()
            ?.takeIf { BodyCheck.wholeSince(it, listOf(on), fit) }
    }

    /**
     * The wedge taken off where the edge ends amid faces that go on past it: the chamfer's own face goes straight on
     * ([PastEnds]) until those faces cut it off. It goes on as far as the corner of a square chamfer lies from its edge,
     * the furthest a face the edge ends at can keep a piece of the wedge.
     */
    fun goneStraightOn(on: Body, curve: Curve): Body? {
        if (!ctx.convex || ctx.isPartOfAnEdge) return null
        val sp = openSpan(curve) ?: return null
        val rails = generalRails(curve, sp, past = PastEnds(ownWays = true)) ?: return null
        val further = { end: Vertex, speed: Double -> if (ctx.isFree(end)) size * sqrt(two) / speed else 0.0 }
        val (low, high) = sp.from - further(sp.startV, sp.speedStart) to sp.to + further(sp.endV, sp.speedEnd)
        val wedge = rails(low, high)?.let { buildRuledWedge(low, high, it) } ?: return null
        return outcomeOf { cutSingleOrIsolated(on, wedge) }.orNull()
            ?.takeIf { BodyCheck.wholeSince(it, listOf(on), fit) }
    }

    /** [runOut] of an edge that runs on into others at both its ends. */
    fun runOutAtBothEnds(on: Body): Body? = openSpan(ctx.edge.curve)
        ?.takeIf { ctx.nextFrom(it.startV) != null && ctx.nextFrom(it.endV) != null }
        ?.let { runOut(on, ctx.edge.curve, it) }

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
        val h = turns.step(span, speedMid)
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
        val cut = job.cut(low, high) ?: return null
        val mine = cut.lumps.filter(ctx::holdsEdge)
        if (mine.isEmpty() && cut.lumps.isNotEmpty()) return null
        val ps = sampleParams(job.curve, sp, mine, pastEnds = !cornersFarOn)
        val slack = max(size, ctx.curvedEnds.reach) + max(fit.linear, ctx.body.fit)
        val pastLow = job.freeLow && !stops.first && ps.any { it < sp.from - slack / sp.speedStart }
        val pastHigh = job.freeHigh && !stops.second && ps.any { it > sp.to + slack / sp.speedEnd }
        val past = pastLow || pastHigh
        val done = if (mine.size == cut.lumps.size || past) {
            cut.made.takeIf { past || cut.sound }
        } else {
            trimGeneralLump(on, job, cut, low..high, ps)?.takeIf { BodyCheck.wholeSince(it, listOf(on), fit) }
        }
        return done?.let { RunAttempt(it, pastLow, pastHigh) }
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
        cut: WedgeCut,
        bounds: ClosedFloatingPointRange<Double>,
        ps: List<Double>,
    ): Body? {
        val lo = max(bounds.start, ps.min() - size / job.sp.speedStart)
        val hi = min(bounds.endInclusive, ps.max() + size / job.sp.speedEnd)
        return job.cut(lo, hi)?.let { trimmed -> trimmed.made.takeIf { trimmed.lumps.all(ctx::holdsEdge) } }
            ?: ctx.isolatedCut(on, cut.tool, cut.lumps.filter(ctx::holdsEdge), cut.lumps)
    }

    private fun generalCarryStep(end: CarryEnd, carryFreeConcave: Boolean): Double {
        val wallHere = ctx.walls.any { abs(it.surface.signedDistance(end.vertex.position)) <= max(fit.linear, ctx.body.fit) * four }
        return when {
            !end.free || end.stopped -> 0.0
            ctx.convex -> max(size * two / end.speed, end.span * quarter)
            wallHere -> size / end.speed
            ctx.curvedEnds.reachAt(end.vertex) > 0.0 -> ctx.curvedEnds.reachAt(end.vertex) / end.speed
            carryFreeConcave && ctx.curvedEnds.runsInto(end.vertex) -> size / end.speed
            carryFreeConcave -> min(size / end.speed, end.span * quarter)
            else -> 0.0
        }
    }

    /** The wedge between two parameters of [curve]; past an end it is carried straight on. */
    private fun generalWedgeBuilder(curve: Curve, sp: CurveSpan): ((Double, Double) -> Body?)? =
        generalRails(curve, sp)?.let { rails -> { low, high -> rails(low, high)?.let { buildRuledWedge(low, high, it) } } }

    /**
     * The three rails of the wedge along [curve], from one parameter to another; past an end of [sp] they are carried on as
     * [past] has it. None where its ends would pass through each other, as on a round it goes all but wholly about, for that
     * wedge is no solid.
     */
    private fun generalRails(
        curve: Curve,
        sp: CurveSpan,
        ease: JointEase? = easeOf(curve, sp),
        past: PastEnds = PastEnds(),
        tight: Boolean = false,
    ): ((Double, Double) -> List<BSplineCurve>?)? {
        val startSec = chamferSection(curve, sp.span, sp.from, tight, ease) ?: return null
        val endSec = chamferSection(curve, sp.span, sp.to, tight, ease) ?: return null
        val midSec = midSection(curve, sp, tight, ease) ?: return null
        val midDeriv = curve.derivative((sp.from + sp.to) * half)
        val flipOrder = (((midSec.second - midSec.first) cross (midSec.third - midSec.first)) dot midDeriv) < 0.0
        val order = { s: Triple<Vec3, Vec3, Vec3> -> if (flipOrder) Triple(s.second, s.first, s.third) else s }
        val s0 = order(startSec)
        val s1 = order(endSec)
        val tangentStart = curve.derivative(sp.from)
        val tangentEnd = curve.derivative(sp.to)
        // The section [by] past an end, whose own is [last], in the curve's parameter.
        val along = { bend: Bend?, end: Vec3, tangent: Vec3, last: Triple<Vec3, Vec3, Vec3>, by: Double ->
            bend?.let { sectionPast(it, end, by * tangent.length, tight) }?.let(order)
                ?: last.mapEach { bend?.carried(it, by * tangent.length) ?: (it + tangent * by) }
        }
        val h = turns.step(sp.span, sp.speedMid)
        val section = { t: Double -> chamferSection(curve, sp.span, t, tight, ease)?.let(order) }
        val (before, after) = if (past.ownWays) {
            (waysOn(curve, s0, sp.from, h, section) ?: return null) to (waysOn(curve, s1, sp.to, -h, section) ?: return null)
        } else {
            { by: Double -> along(past.bends.first, curve.point(sp.from), tangentStart, s0, by) } to
                { by: Double -> along(past.bends.second, curve.point(sp.to), tangentEnd, s1, by) }
        }
        val evalAt = { t: Double ->
            when {
                t <= sp.from -> before(t - sp.from)
                t >= sp.to -> after(t - sp.to)
                else -> section(t) ?: s0
            }
        }
        val straight = tangentStart.takeIf { past.straightOn(past.bends.first) } to tangentEnd.takeIf { past.straightOn(past.bends.second) }
        val derivAt = { t: Double, pick: (Triple<Vec3, Vec3, Vec3>) -> Vec3 -> railSlope(t, sp, straight, h) { pick(evalAt(it)) } }
        return { low, high -> partedRails(low, high, sp, evalAt, derivAt) }
    }

    /** The three rails through [evalAt] from [low] to [high]; null where the wedge's ends would pass through each other. */
    private fun partedRails(
        low: Double,
        high: Double,
        sp: CurveSpan,
        evalAt: (Double) -> Triple<Vec3, Vec3, Vec3>,
        derivAt: (Double, (Triple<Vec3, Vec3, Vec3>) -> Vec3) -> Vec3,
    ): List<BSplineCurve>? {
        if (cross(evalAt(low).toList(), evalAt(high).toList())) return null
        return fitThreeRails(low, high, listOf(sp.from, sp.to).filter { it > low && it < high }, evalAt, derivAt)
    }

    /**
     * The section so far past [end], whose own is [last]: each corner goes straight on as it moves along [curve] there, read
     * [inward] from it. Null where one goes back against the curve, which folds the wedge.
     */
    private fun waysOn(
        curve: Curve,
        last: Triple<Vec3, Vec3, Vec3>,
        end: Double,
        inward: Double,
        section: (Double) -> Triple<Vec3, Vec3, Vec3>?,
    ): ((Double) -> Triple<Vec3, Vec3, Vec3>)? {
        val next = section(end + inward) ?: return null
        val (a, b, c) = Triple(next.first - last.first, next.second - last.second, next.third - last.third).mapEach { it / inward }
        val travel = curve.derivative(end)
        if (listOf(a, b, c).any { it dot travel <= 0.0 }) return null
        return { by -> Triple(last.first + a * by, last.second + b * by, last.third + c * by) }
    }

    /**
     * How a wedge's rail [at] runs at [t], read [h] either side of it: on its own side of an end of [sp] alone, where the
     * way the sections run changes. Past an end it goes on [straight] from, it runs as given there.
     */
    private fun railSlope(t: Double, sp: CurveSpan, straight: Pair<Vec3?, Vec3?>, h: Double, at: (Double) -> Vec3): Vec3 {
        val between = { a: Double, b: Double -> (at(b) - at(a)) / (b - a) }
        return when {
            t < sp.from -> straight.first ?: between(t - h, min(sp.from, t + h))
            t > sp.to -> straight.second ?: between(max(sp.to, t - h), t + h)
            else -> between(max(sp.from, t - h), min(sp.to, t + h))
        }
    }

    /** The line both faces' surfaces share past the edge's ends; null beside a B-spline, whose surface stops at its borders. */
    private val runOnEdge by lazy {
        listOf(ctx.first.surface, ctx.second.surface).takeIf { beside -> beside.none { it is BSplineSurface } }
            ?.let { (first, second) -> EdgeRunOn(first, second, fit) }
    }

    /** The section [by] past [end], the edge's end, on the line both surfaces go on to share there, found beside [bend]. */
    private fun sectionPast(bend: Bend, end: Vec3, by: Double, tight: Boolean): Triple<Vec3, Vec3, Vec3>? = runOnEdge?.let { shared ->
        val near = bend.carried(end, by)
        val ahead = bend.direction(near)
        shared.pointBy(near, ahead)?.let { at -> sectionAt(at, shared.travel(at, ahead), tight) }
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
        val h = turns.step(sp.span, sp.speedMid)
        val evalAt = { t: Double -> order(chamferSection(curve, sp.span, t, tight = true, ease) ?: startSec) }
        val derivAt = { t: Double, pick: (Triple<Vec3, Vec3, Vec3>) -> Vec3 ->
            val a = max(sp.from, t - h)
            val b = min(sp.to, t + h)
            (pick(evalAt(b)) - pick(evalAt(a))) / (b - a)
        }
        val wedge = buildRuledWedge(sp.from, sp.to, fitThreeRails(sp.from, sp.to, emptyList(), evalAt, derivAt)) ?: return null
        return outcomeOf { cutSingleOrIsolated(on, wedge) }.orNull()
    }

    private fun cutSingleOrIsolated(on: Body, wedge: Body): Body? = cutAlone(on, wedge)?.takeIf(ctx::leavesNoWall)

    /** [on] cut by [wedge] where the edge is alone, walls the wedge leaves and all. */
    private fun cutAlone(on: Body, wedge: Body): Body? {
        val clipped = ctx.ended(wedge)
        val (made, lumps) = ctx.cut(on, clipped)
        val mine = lumps.filter(ctx::holdsEdge)
        return when {
            mine.isEmpty() -> null
            mine.size == lumps.size -> made
            else -> ctx.isolatedCut(on, clipped, mine, lumps)
        }
    }

    /**
     * Planar midpoint bevel prism for tight-curvature edges (such as knurl grooves or narrow teeth where the curve's
     * radius is smaller than the chamfer size so sweeping a normal section folds over itself).
     */
    fun applyPlanarBevel(on: Body, curve: Curve): Body? {
        if (ctx.isPartOfAnEdge) return null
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

    /** The section at the middle of [sp]; null where one between its ends has no shape. */
    private fun midSection(curve: Curve, sp: CurveSpan, tight: Boolean, ease: JointEase?): Triple<Vec3, Vec3, Vec3>? =
        chamferSection(curve, sp.span, (sp.from + sp.to) * half, tight, ease)
            ?.takeIf { innerChecks.none { chamferSection(curve, sp.span, sp.from + sp.span * it, tight, ease) == null } }

    private fun chamferSection(curve: Curve, span: Double, t: Double, tight: Boolean, ease: JointEase? = null): Triple<Vec3, Vec3, Vec3>? {
        val rawT = curve.derivative(t)
        if (rawT.length * span <= fit.linear) return null
        val p = ease?.point(t, curve.point(t)) ?: curve.point(t)
        val travel = ease?.travel(t, rawT.normalized()) ?: rawT.normalized()
        return sectionAt(p, travel, tight)
    }

    private fun sectionAt(p: Vec3, travel: Vec3, tight: Boolean): Triple<Vec3, Vec3, Vec3>? {
        val intoA = (ctx.first.normalAt(p) cross travel).takeIf { it.length > fit.angular }?.normalized()
        val intoB = (travel cross ctx.second.normalAt(p)).takeIf { it.length > fit.angular }?.normalized()
        return if (intoA == null || intoB == null) {
            null
        } else {
            val pA = setback.at(ctx.first, p, travel, intoA, ctx.d1)
            val pB = setback.at(ctx.second, p, travel, intoB, ctx.d2)
            chamferTriangle3D(p, pA, pB, tight)
        }
    }

    /** How far past the bevel's sides the wedge of an inside edge stands in the walls, the edge lying [depth] under the bevel. */
    internal fun insideOverhang(depth: Double): Double = min(size * tightConcaveShare, depth * quarter).coerceAtLeast(fit.linear * four)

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
            !ctx.convex -> insideOverhang(depth)
            tight -> max(size * tightConvexShare, fit.linear * four)
            else -> size
        }
        // Inside a boss tighter than the chamfer is deep, the wedge's back folds over itself unless it keeps close to the edge.
        val back = if (tight && !ctx.convex) ext else depth + ext
        return Triple(pA - dir * ext, pB + dir * ext, p + nOut * back)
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

    /** Whether the flat triangles [a] and [b] pass through each other: a side of one through the other's inside, clear of its rim. */
    private fun cross(a: List<Vec3>, b: List<Vec3>): Boolean = pierces(a, b) || pierces(b, a)

    private fun pierces(sides: List<Vec3>, triangle: List<Vec3>): Boolean {
        val (p, q, r) = triangle
        val normal = ((q - p) cross (r - p)).takeIf { it.length > 0.0 }?.normalized() ?: return false
        return sides.indices.any { i ->
            val (from, to) = sides[i] to sides[(i + 1) % sides.size]
            val (above, below) = ((from - p) dot normal) to ((to - p) dot normal)
            val through = min(above, below) < -fit.linear && max(above, below) > fit.linear
            through && (from + (to - from) * (above / (above - below))).let { at ->
                triangle.indices.all { j ->
                    val side = (triangle[(j + 1) % triangle.size] - triangle[j]).normalized()
                    ((normal cross side) dot (at - triangle[j])) > fit.linear
                }
            }
        }
    }

    /** Whether a side of the wedge between [rails] runs back while another runs on, as inside a round tighter than the wedge is deep. */
    private fun foldsOver(rails: List<BSplineCurve>): Boolean {
        val stations = rails.flatMap(BSplineCurve::knots).distinct().sorted()
        return (stations + stations.zipWithNext { a, b -> (a + b) * half }).any { t ->
            val runs = rails.map { it.derivative(t) }
            runs.indices.any { (runs[it] dot runs[(it + 1) % runs.size]) <= 0.0 }
        }
    }

    internal fun buildRuledWedge(low: Double, high: Double, rails: List<BSplineCurve>): Body? {
        if (!ctx.convex && foldsOver(rails)) return null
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

private inline fun <T, R> Triple<T, T, T>.mapEach(of: (T) -> R): Triple<R, R, R> = Triple(of(first), of(second), of(third))
