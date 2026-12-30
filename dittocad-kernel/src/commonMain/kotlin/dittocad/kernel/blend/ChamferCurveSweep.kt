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
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.circleThrough
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.locate
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt

/** The wedges of [ctx], their sides passing over onto other faces where [passed] ([PassedSides]). */
internal class ChamferCurveSweep(internal val ctx: CarriedChamferContext, private val passed: PassedSides.Wedge? = null) {
    internal val fit = ctx.fit
    internal val size = ctx.size
    internal val half = 0.5
    internal val quarter = 0.25
    internal val two = 2.0
    internal val four = 4.0
    internal val ten = 10.0
    internal val twenty = 20.0
    internal val tightConcaveShare = 0.05
    private val tightConvexShare = 0.1
    internal val bevelConvexShare = 0.15
    internal val bevelSamples = 8
    private val innerChecks = listOf(0.25, 0.5, 0.75)
    private val fullChecks = listOf(0.25, 0.5, 0.75, 1.0)

    private val turns = EdgeTurns(ctx)
    internal val standing = StandingEnds(ctx)
    private val setback = ctx.setback
    private val contacts = LinkedHashMap<Pair<Curve, JointEase?>, LinkedHashMap<Double, Triple<Vec3, Vec3, Vec3>?>>()
    internal val ruled = RuledWedge(ctx)
    internal val fullCuts = FullWedgeCuts { p ->
        ctx.edge.curve.parameterRunOn(p) in min(ctx.edge.start, ctx.edge.end)..max(ctx.edge.start, ctx.edge.end)
    }

    /** The rails a wedge runs [along] between two parameters, [full] where its sections beside the edge are those of a whole-size wedge. */
    internal class WedgeRails(val along: (Double, Double) -> List<BSplineCurve>?, val full: Boolean = false) {
        // The fold check already fits the first extent. Only a different pair of ends needs another fit.
        fun checked(ruled: RuledWedge, low: Double, high: Double): WedgeRails? {
            val first = along(low, high)?.takeUnless(ruled::foldsOver) ?: return null
            val fitted = { a: Double, b: Double ->
                if (a.toBits() == low.toBits() && b.toBits() == high.toBits()) first else along(a, b)
            }
            return WedgeRails(fitted, full)
        }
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

    /**
     * [runOut] of the last edge of a run of picked ones, an outside line or arc, where it goes on into one not picked: cut
     * exactly it would keep a flat end, which the run hides ([CarriedChamferContext.leavesNoWall]). Null for any other.
     */
    fun runOutOfRun(on: Body, curve: Curve): Body? =
        if (ctx.runsOutFirst) openSpan(curve)?.let { runOut(on, curve, it) } else null

    /** General swept 3-rail ruled BSplineSurface chamfer wedge for any open or closed curve between two smooth surfaces. */
    fun applyGeneralCurve(
        on: Body,
        curve: Curve,
        runOutTried: Boolean = false,
        attempts: ChamferAttempts = ChamferAttempts(this),
    ): Body? {
        if (ctx.edge.isClosed) return applyClosedCurve(on, curve, attempts)
        val sp = openSpan(curve) ?: return null
        fun runPastEnd() = if (runOutTried) null else attempts.swept { it.runOut(on, curve, sp) }
        fun sweepEdge() = attempts.swept { it.applyOpenCurve(on, curve, sp) }

        // The last edge of a run hides no end left standing, as one alone does: where it runs on, it is run out first.
        return if (ctx.joints.isNotEmpty() && ctx.runsOnAtAnEnd) {
            runPastEnd() ?: sweepEdge()
        } else {
            sweepEdge() ?: runPastEnd()
        }
    }

    private fun applyOpenCurve(on: Body, curve: Curve, sp: CurveSpan): Body? {
        val buildWedge = generalWedgeBuilder(curve, sp) ?: return null
        val job = sweepJob(on, curve, sp, buildWedge)
        val firstRange = generalRange(job, carryFreeConcave = false)
        var farCouldDiffer = false
        fun attempt(range: ClosedFloatingPointRange<Double>, cornersFarOn: Boolean = false) =
            outcomeOf { runGeneralMode(on, job, range, cornersFarOn) { farCouldDiffer = true } }.orNull()

        val first = attempt(firstRange)
        val chosen = first ?: if (!ctx.convex) {
            val carried = generalRange(job, carryFreeConcave = true)
            if (carried == firstRange) null else attempt(carried)
        } else {
            null
        }
        // A bend swept soundly round is nearer its chamfer than the flat bevel left to try, though a sharp corner lies far on.
        return chosen ?: applyTightGeneralCurve(on, curve, sp)
            ?: if (curve is Line || !farCouldDiffer) null else attempt(firstRange, cornersFarOn = true)
    }

    private fun sweepJob(on: Body, curve: Curve, sp: CurveSpan, buildWedge: (Double, Double) -> Body?): SweepJob {
        val sound = { made: Body -> BodyCheck.wholeSince(made, listOf(on), fit) }
        val ended = { low: Double, high: Double -> buildWedge(low, high)?.let(ctx::ended) }
        return SweepJob(curve, sp, ctx.isFree(sp.startV) to ctx.isFree(sp.endV), ended, { standing.of(on, it) }) { tool ->
            val (made, lumps) = fullCuts.cut { ctx.cut(on, tool) }
            WedgeCut(tool, made, lumps, sound)
        }
    }

    /**
     * The wedge taken off where the edge runs on smoothly into one not picked: past such an end it follows the line the two
     * surfaces go on to share, or keeps bending as the edge does there, and the next edge bends otherwise, so what it takes
     * narrows to nothing beside that edge.
     */
    private fun runOut(on: Body, curve: Curve, sp: CurveSpan): Body? {
        ChamferSweepWork.runOutCalls++
        val ends = if (ctx.isPartOfAnEdge) null else runOutEnds(curve, sp)
        if (ends == null) return null
        val steps = { bend: Bend?, end: Vertex, speed: Double ->
            bend?.let { it.reaches.map { by -> by / speed } }
                ?: listOf(generalCarryStep(CarryEnd(end !in ctx.joints, end, speed, sp.span), false))
        }
        val lows = steps(ends[0], sp.startV, sp.speedStart).map { sp.from - it }
        val highs = steps(ends[1], sp.endV, sp.speedEnd).map { sp.to + it }
        // A wedge standing its whole size out of the edge folds over itself inside a round tighter than that, and one that
        // folds is no solid a wall could end: longer, it folds as well.
        val rails = listOf(false, true).mapNotNull { tight ->
            generalRails(curve, sp, past = PastEnds(ends[0] to ends[1]), tight = tight)?.let { WedgeRails(it, full = !tight) }
        }.mapNotNull { if (ctx.farWalls.isEmpty()) it else it.checked(ruled, lows.first(), highs.first()) }
        val rims = listOf(sp.startV, sp.endV).filterIndexed { at, _ -> ends[at] == null }.mapNotNull(ctx::rimPast)
        return firstWhole(on, lows to highs, rails, ctx.walls + rims)?.takeIf(ctx::leavesNoRim)
            ?: ctx.fallenEnds.takeIf { it.walls.isNotEmpty() }?.let { fallen ->
                val deep = listOf(false, true).mapNotNull {
                    generalRails(curve, sp, past = PastEnds(ends[0] to ends[1], under = fallen::under), tight = it)?.let(::WedgeRails)
                }
                firstWhole(on, lows to highs, deep, ctx.walls + fallen.walls)
            }
    }

    private fun runOutEnds(curve: Curve, sp: CurveSpan): List<Bend?>? {
        val ends = listOf(sp.from to sp.startV, sp.to to sp.endV).map { (at, end) ->
            (ctx.nextFrom(end) ?: ctx.nextPastTurn(end))?.let { next ->
                turns.leaving(turns.at(curve, at, sp.from, sp.to), next, end) ?: return null
            }
        }
        return ends.takeUnless { it.all { bend -> bend == null } }
    }

    /**
     * The wedge of an outside edge that runs on smoothly into one it does not part from by bending otherwise: it narrows to
     * nothing beside that one ([NarrowingBeside]), and past an end where the edge stops goes on round the edge's own bend.
     * Null where the bevel has not its width all along the edge, on the solid's skin or to a wall it stops at.
     */
    fun narrowedBeside(on: Body): Body? {
        val curve = ctx.edge.curve
        val sp = openSpan(curve)?.takeIf { ctx.convex && !ctx.isPartOfAnEdge } ?: return null
        val ends = listOf(sp.from to sp.startV, sp.to to sp.endV)
        val narrowing = ends.map { (_, end) -> ctx.nextFrom(end)?.let { NarrowingBeside(it, end, size) } }
        val cutting = ctx.facesAcrossTheBevel()
        val walls = ctx.walls - cutting
        val fits = ctx.roundWalls.none { it in cutting } && ctx.liesOnTheSkin(walls + ctx.roundWalls)
        if (narrowing.all { it == null } || !fits) return null
        val bends = ends.map { (at, _) -> Bend.onwards(turns.at(curve, at, sp.from, sp.to)) }
        val past = PastEnds(bends[0] to bends[1], narrowing = narrowing[0] to narrowing[1])
        val (before, after) = narrowing.zip(bends) { one, bend -> one?.past ?: bend?.quarter ?: (size * two) }
        val rails = listOf(false, true).mapNotNull { tight -> generalRails(curve, sp, past = past, tight = tight)?.let(::WedgeRails) }
        return firstWhole(on, listOf(sp.from - before / sp.speedStart) to listOf(sp.to + after / sp.speedEnd), rails, walls)
    }

    /** A wedge cut off at the walls, null where it cannot be, a whole-size one where [full], and which of its ends would be left standing. */
    private class EndedWedge(val tool: Body?, val full: Boolean, val stands: List<String>)

    /** The wedge along these rails from [low] to [high], ended at [walls]; null where it is no whole solid, asked only where no end of it stands. */
    private fun WedgeRails.ended(on: Body, low: Double, high: Double, walls: List<Face>): EndedWedge? =
        along(low, high)?.let { ruled.shape(low, high, it) }?.let { ended(on, it, walls, full) }

    /**
     * [wedge] ended at [walls]; null where it is no whole solid. That is asked last, as it takes longer than to see an end would
     * stand, but where a wall cuts the wedge off: to cut one that folds over takes longer still.
     */
    private fun ended(on: Body, wedge: Body, walls: List<Face>, full: Boolean): EndedWedge? {
        val clear = ctx.isClear(wedge, walls)
        if (!clear && !ruled.isWhole(wedge)) return null
        val tool = outcomeOf { ctx.ended(wedge, walls) }.orNull()
        val stands = tool?.let { standing.of(on, it) }.orEmpty()
        return EndedWedge(tool, full, stands).takeIf { !clear || stands.isNotEmpty() || ruled.isWhole(wedge) }
    }

    /** [on] cut by [tool], which is a whole-size wedge where [full]. */
    private fun cutBy(on: Body, tool: Body, full: Boolean): Body? =
        outcomeOf { if (full) fullCuts.cut { cutBy(on, tool) } else cutBy(on, tool) }.orNull()

    /** [on] cut by the first wedge along [rails], from one of the first of [ends] to one of the second, ended at [walls], that leaves it whole. */
    private fun firstWhole(on: Body, ends: Pair<List<Double>, List<Double>>, rails: List<WedgeRails>, walls: List<Face>): Body? {
        val (lows, highs) = ends
        // The lengths that left their own end standing as a wall: they leave it however far the wedge goes the other way.
        val short = LinkedHashSet<Double>()
        return highs.flatMap { high -> lows.map { it to high } }.firstNotNullOfOrNull { (low, high) ->
            val wedge = if (low in short || high in short) {
                null
            } else {
                rails.firstNotNullOfOrNull { it.ended(on, low, high, walls) }
            }
            val stands = wedge?.stands.orEmpty()
            if ("low" in stands) short += low
            if ("high" in stands) short += high
            val made = wedge?.tool?.takeIf { stands.isEmpty() }?.let { cutBy(on, it, wedge.full) }
            if (made?.let { ctx.keepsEnd(it, "low") } == true) short += low
            if (made?.let { ctx.keepsEnd(it, "high") } == true) short += high
            made?.takeIf { ctx.leavesNoWall(it) && BodyCheck.wholeSince(it, listOf(on), fit) }
        }
    }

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
            val cut = rails(from, to)?.let { ruled.between(from, to, it) }?.let { outcomeOf { ctx.cut(on, ctx.ended(it)) }.orNull() }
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
        val wedge = rails?.invoke(low, high)?.let { ruled.shape(low, high, it) } ?: return null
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
        val wedge = rails(low, high)?.let { ruled.shape(low, high, it) } ?: return null
        return outcomeOf { fullCuts.cut { cutSingleOrIsolated(on, wedge) } }.orNull()
            ?.takeIf { BodyCheck.wholeSince(it, listOf(on), fit) }
    }

    /**
     * The wedge added beside a hollow ([CarriedChamferContext.hollows]) as far as the line at an end where its side goes on
     * into another face ([rimPast]): the hollow narrows the face beside the edge to nothing there.
     */
    fun endedAtRims(on: Body, curve: Curve): Body? {
        if (ctx.convex || ctx.hollows.isEmpty()) return null
        val sp = openSpan(curve) ?: return null
        val ends = listOf(Triple(sp.from, sp.startV, sp.speedStart), Triple(sp.to, sp.endV, sp.speedEnd))
        val rims = ends.map { ctx.rimPast(it.second) }.takeIf { all -> all.any { it != null } } ?: return null
        val bends = ends.zip(rims) { (at, _, _), rim -> rim?.let { Bend.onwards(turns.at(curve, at, sp.from, sp.to)) } }
        val rails = generalRails(curve, sp, past = PastEnds(bends[0] to bends[1]), tight = true) ?: return null
        val (low, high) = ends.zip(rims) { (_, _, speed), rim -> if (rim == null) 0.0 else size / speed }
        return firstWhole(
            on,
            listOf(sp.from - low) to listOf(sp.to + high),
            listOf(WedgeRails(rails)),
            ctx.walls + ctx.hollows + rims.filterNotNull(),
        )?.takeIf(ctx::leavesNoRim)
    }

    /** The wedges of an open edge carried on past its ends as it bends there, or round the arc it is on the whole ([arcAlong]). */
    val onwardWedges: OnwardWedges? by lazy {
        val curve = ctx.edge.curve
        openSpan(curve)?.let { own -> arcAlong(curve, own) ?: (curve to own) }?.let { (along, sp) -> onward(along, sp) }
    }

    private fun onward(curve: Curve, sp: CurveSpan): OnwardWedges? {
        val (first, last) = listOf(sp.from, sp.to).map { Bend.onwards(turns.at(curve, it, sp.from, sp.to)) }
        val rails = generalRails(curve, sp, past = PastEnds(first to last), tight = true) ?: return null
        val turn = two * PI / max(first?.tightness ?: 0.0, last?.tightness ?: 0.0)
        return OnwardWedges(turn - sp.span * sp.speedMid) { before, after ->
            val (low, high) = sp.from - before / sp.speedStart to sp.to + after / sp.speedEnd
            rails(low, high)?.let { ruled.between(low, high, it) }
        }
    }

    /**
     * The arc through the ends and the middle of the edge on [curve], where a file's spline follows it so nearly that the
     * wedge along it stands in the walls all the way; null for any other edge.
     */
    private fun arcAlong(curve: Curve, sp: CurveSpan): Pair<Curve, CurveSpan>? {
        val (a, b, c) = Triple(sp.from, (sp.from + sp.to) * half, sp.to).mapEach(curve::point)
        val overhang = chamferSection(curve, sp.span, (sp.from + sp.to) * half, tight = true)?.third?.distanceTo(b) ?: 0.0
        val circle = if (((b - a) cross (c - a)).length > fit.linear * a.distanceTo(c)) circleThrough(a, b, c) else return null
        val (from, to) = circle.parameter(a) to circle.parameter(c)
        return (circle to CurveSpan(from, if (to > from) to else to + two * PI, sp.verts, circle.radius.let { Triple(it, it, it) }))
            .takeIf { ctx.edge.sampled().all { circle.point(circle.parameter(it)).distanceTo(it) < overhang } }
    }

    /** [runOut] of an edge that runs on into others at both its ends. */
    fun runOutAtBothEnds(on: Body): Body? = openSpan(ctx.edge.curve)
        ?.takeIf { ctx.nextFrom(it.startV) != null && ctx.nextFrom(it.endV) != null }
        ?.let { runOut(on, ctx.edge.curve, it) }

    /** The wedge that goes straight on past both ends of the edge, as far past each as told for it. */
    val straightWedge: ((Vertex) -> Double) -> Body? = { reach ->
        openSpan(ctx.edge.curve)?.let { sp ->
            val (low, high) = sp.from - reach(sp.startV) / sp.speedStart to sp.to + reach(sp.endV) / sp.speedEnd
            generalWedgeBuilder(ctx.edge.curve, sp)?.invoke(low, high)
        }
    }

    private fun applyClosedCurve(on: Body, curve: Curve, attempts: ChamferAttempts): Body? {
        val from = min(ctx.edge.start, ctx.edge.end)
        val to = max(ctx.edge.start, ctx.edge.end)
        val span = to - from
        val mid = (from + to) * half
        val speedMid = curve.derivative(mid).length
        if (span <= 0.0 || span * speedMid <= fit.linear) return null
        return listOf(true, false).firstNotNullOfOrNull { tight ->
            attempts.independent { pass ->
                outcomeOf { pass.buildClosedRing(curve, from..to, speedMid, tight)?.let { pass.cutSingleOrIsolated(on, it) } }.orNull()
            }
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
        val evalAt = railSections { t: Double -> order(chamferSection(curve, span, wrap(t), tight) ?: midSec) }
        val h = turns.step(span, speedMid)
        val derivAt = { t: Double, pick: (Triple<Vec3, Vec3, Vec3>) -> Vec3 ->
            (pick(evalAt(t + h)) - pick(evalAt(t - h))) / (two * h)
        }
        val railsA = fitThreeRails(from, mid, emptyList(), evalAt, derivAt)
        val railsB = fitThreeRails(mid, to, emptyList(), evalAt, derivAt)
        return ruled.ring(from, mid, to, railsA, railsB)
    }

    private fun generalRange(job: SweepJob, carryFreeConcave: Boolean): ClosedFloatingPointRange<Double> {
        val sp = job.sp
        val low = sp.from - generalCarryStep(CarryEnd(job.freeLow, sp.startV, sp.speedStart, sp.span), carryFreeConcave)
        val high = sp.to + generalCarryStep(CarryEnd(job.freeHigh, sp.endV, sp.speedEnd, sp.span), carryFreeConcave)
        return low..high
    }

    /**
     * The wedge of [job] taken off [on]; past an end where a corner of what goes lies further on than its size. With
     * [cornersFarOn] a corner past the end of a curve that stops is read at that end, so a sharp one does not count.
     */
    private fun runGeneralMode(
        on: Body,
        job: SweepJob,
        ends: ClosedFloatingPointRange<Double>,
        cornersFarOn: Boolean,
        onFarSensitive: () -> Unit,
    ): Body? = if (leavesEndStanding(job, ends.start, ends.endInclusive)) null else cutAttempt(on, job, ends, cornersFarOn, onFarSensitive)

    private fun cutAttempt(
        on: Body,
        job: SweepJob,
        ends: ClosedFloatingPointRange<Double>,
        cornersFarOn: Boolean,
        onFarSensitive: () -> Unit,
    ): Body? {
        val sp = job.sp
        val cut = job.cut(ends.start, ends.endInclusive) ?: return null
        val mine = ctx.atEdge(cut.lumps)
        if (mine.isEmpty() && cut.lumps.isNotEmpty()) return null
        val ps = sampleParams(job.curve, sp, mine, pastEnds = !cornersFarOn)
        val pastEnd = (job.freeLow && ps.any { it < sp.from - slack / sp.speedStart }) ||
            (job.freeHigh && ps.any { it > sp.to + slack / sp.speedEnd })
        if (!cornersFarOn && (pastEnd || mine.size != cut.lumps.size)) onFarSensitive()
        val done = when {
            pastEnd -> null
            mine.size == cut.lumps.size -> cut.made
            else -> trimGeneralLump(on, job, cut, ends, ps)
        }
        return done?.takeIf(ctx::leavesNoWall)?.takeIf { if (it === cut.made) cut.sound else BodyCheck.wholeSince(it, listOf(on), fit) }
    }

    /** How far past the edge's end what a wedge takes there may still reach. */
    private val slack: Double get() = max(size, ctx.curvedEnds.reach) + max(fit.linear, ctx.body.fit)

    private fun leavesEndStanding(job: SweepJob, low: Double, high: Double): Boolean = job.standing(low, high).isNotEmpty()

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
        return job.cut(lo, hi)?.let { trimmed -> trimmed.made.takeIf { ctx.allAtEdge(trimmed.lumps) } }
            ?: ctx.isolatedCut(on, cut.tool, ctx.atEdge(cut.lumps), cut.lumps)
    }

    private fun generalCarryStep(end: CarryEnd, carryFreeConcave: Boolean): Double {
        val wallHere = ctx.walls.any { abs(it.surface.signedDistance(end.vertex.position)) <= max(fit.linear, ctx.body.fit) * four }
        return when {
            !end.free -> 0.0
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
        generalRails(curve, sp)?.let { rails -> { low, high -> rails(low, high)?.let { ruled.between(low, high, it) } } }

    /** Those of [tangents] the section is moved straight on along past the edge's ends; neither where the wedge widens there ([passed]). */
    private fun PastEnds.unwidened(tangents: Pair<Vec3, Vec3>): Pair<Vec3?, Vec3?> =
        if (passed == null) straight(tangents) else null to null

    /** The wedge's sections at the two ends of [sp] on [curve]; null where it has none. */
    private fun endSections(
        curve: Curve,
        sp: CurveSpan,
        tight: Boolean,
        ease: JointEase?,
    ): Pair<Triple<Vec3, Vec3, Vec3>, Triple<Vec3, Vec3, Vec3>>? {
        val start = chamferSection(curve, sp.span, sp.from, tight, ease) ?: return null
        return chamferSection(curve, sp.span, sp.to, tight, ease)?.let { start to it }
    }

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
        val (startSec, endSec) = endSections(curve, sp, tight, ease) ?: return null
        val midSec = midSection(curve, sp, tight, ease) ?: return null
        val midDeriv = curve.derivative((sp.from + sp.to) * half)
        val flipOrder = (((midSec.second - midSec.first) cross (midSec.third - midSec.first)) dot midDeriv) < 0.0
        val order = past.order(flipOrder)
        val s0 = order(startSec)
        val s1 = order(endSec)
        val tangentStart = curve.derivative(sp.from)
        val tangentEnd = curve.derivative(sp.to)
        // The section [by] past an end, whose own is [last] before it is put in [order], in the curve's parameter.
        val along = { bend: Bend?, end: Vec3, tangent: Vec3, last: Triple<Vec3, Vec3, Vec3>, by: Double ->
            bend?.let { sectionPast(it, end, by * tangent.length, tight) }?.let(order)
                ?: order(passed?.widened(last, abs(by) * tangent.length) ?: last)
                    .mapEach { bend?.carried(it, by * tangent.length) ?: (it + tangent * by) }
        }
        val h = turns.step(sp.span, sp.speedMid)
        val section = { t: Double -> chamferSection(curve, sp.span, t, tight, ease)?.let(order) }
        val (before, after) = if (past.ownWays) {
            (waysOn(curve, s0, sp.from, h, section) ?: return null) to (waysOn(curve, s1, sp.to, -h, section) ?: return null)
        } else {
            { by: Double ->
                past.narrowing.first?.section(s0, -by * tangentStart.length)
                    ?: along(past.bends.first, curve.point(sp.from), tangentStart, startSec, by)
            } to { by: Double ->
                past.narrowing.second?.section(s1, by * tangentEnd.length)
                    ?: along(past.bends.second, curve.point(sp.to), tangentEnd, endSec, by)
            }
        }
        val evalAt = railSections { t: Double ->
            when {
                t <= sp.from -> before(t - sp.from)
                t >= sp.to -> after(t - sp.to)
                else -> section(t) ?: s0
            }
        }
        val straight = past.unwidened(tangentStart to tangentEnd)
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
        if (ruled.cross(evalAt(low).toList(), evalAt(high).toList())) return null
        return fitThreeRails(low, high, listOf(sp.from, sp.to).filter { it > low && it < high }, evalAt, derivAt)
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
        val evalAt = railSections { t: Double -> order(chamferSection(curve, sp.span, t, tight = true, ease) ?: startSec) }
        val derivAt = { t: Double, pick: (Triple<Vec3, Vec3, Vec3>) -> Vec3 ->
            val a = max(sp.from, t - h)
            val b = min(sp.to, t + h)
            (pick(evalAt(b)) - pick(evalAt(a))) / (b - a)
        }
        val wedge = ruled.shape(sp.from, sp.to, fitThreeRails(sp.from, sp.to, emptyList(), evalAt, derivAt)) ?: return null
        return outcomeOf { cutSingleOrIsolated(on, wedge) }.orNull()
    }

    /** [on] cut by [wedge], [ended] at [walls]; null where an end of it would be left standing. */
    private fun cutSingleOrIsolated(on: Body, wedge: Body, walls: List<Face> = ctx.walls): Body? =
        ended(on, wedge, walls, full = false)?.takeIf { it.stands.isEmpty() }?.tool?.let { cutBy(on, it) }?.takeIf(ctx::leavesNoWall)

    private fun cutBy(on: Body, clipped: Body): Body? {
        val (made, lumps) = ctx.cut(on, clipped)
        val mine = ctx.atEdge(lumps)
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
    fun applyPlanarBevel(on: Body, curve: Curve, skipStoppedFull: Boolean = false): Body? = planarBevel(on, curve, ::cutBy, skipStoppedFull)

    /**
     * How the sections of [sp] are eased onto the sections its ends share with the picked edges they meet there
     * ([ChamferAsk.across]), and onto the edge of the body they stop along ([ChamferAsk.stopAlong]); null where neither end has one.
     */
    private fun easeOf(curve: Curve, sp: CurveSpan): JointEase? {
        val ends = listOf(sp.from to sp.startV, sp.to to sp.endV).map { (t, vertex) ->
            (if (vertex in ctx.joints) ctx.ask.across(vertex) else ctx.ask.stopAlong(vertex))?.let { across ->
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
        val (p, pA, pB) = sectionContacts(curve, span, t, ease) ?: return null
        return chamferTriangle3D(p, pA, pB, tight)
    }

    private fun sectionContacts(curve: Curve, span: Double, t: Double, ease: JointEase?): Triple<Vec3, Vec3, Vec3>? {
        val byParam = contacts.getOrPut(curve to ease) { LinkedHashMap() }
        if (t in byParam) return byParam[t]
        val computed = computeSectionContacts(curve, span, t, ease)
        byParam[t] = computed
        return computed
    }

    private fun computeSectionContacts(curve: Curve, span: Double, t: Double, ease: JointEase?): Triple<Vec3, Vec3, Vec3>? {
        val rawT = curve.derivative(t)
        if (rawT.length * span <= fit.linear) return null
        val p = ease?.point(t, curve.point(t)) ?: curve.point(t)
        val travel = ease?.travel(t, rawT.normalized()) ?: rawT.normalized()
        return contactsAt(p, travel)
    }

    private fun sectionAt(p: Vec3, travel: Vec3, tight: Boolean): Triple<Vec3, Vec3, Vec3>? {
        val (at, pA, pB) = contactsAt(p, travel) ?: return null
        return chamferTriangle3D(at, pA, pB, tight)
    }

    private fun contactsAt(p: Vec3, travel: Vec3): Triple<Vec3, Vec3, Vec3>? {
        val intoA = (ctx.first.normalAt(p) cross travel).takeIf { it.length > fit.angular }?.normalized()
        val intoB = (travel cross ctx.second.normalAt(p)).takeIf { it.length > fit.angular }?.normalized()
        return if (intoA == null || intoB == null) {
            null
        } else {
            ChamferSweepWork.contactSolves++
            val onward = passed?.onward ?: ctx.onward
            val pA = setback.at(ctx.first, p, travel, intoA, ctx.d1, onward.getValue(ctx.first))
            val pB = setback.at(ctx.second, p, travel, intoB, ctx.d2, onward.getValue(ctx.second))
            Triple(p, pA, pB)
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
            passed != null -> size
            !ctx.convex -> insideOverhang(depth)
            tight -> max(size * tightConvexShare, fit.linear * four)
            else -> size
        }
        // Inside a boss tighter than the chamfer is deep, the wedge's back folds over itself unless it keeps close to the edge.
        val back = if (tight && !ctx.convex) ext else depth + ext
        return Triple(pA - dir * ext, pB + dir * ext, p + nOut * back)
    }
}

private class CurveSpan(val from: Double, val to: Double, val verts: Pair<Vertex, Vertex>, val speeds: Triple<Double, Double, Double>) {
    val span: Double get() = to - from
    val startV: Vertex get() = verts.first
    val endV: Vertex get() = verts.second
    val speedStart: Double get() = speeds.first
    val speedEnd: Double get() = speeds.second
    val speedMid: Double get() = speeds.third
}

private fun ChamferCurveSweep.planarBevel(on: Body, curve: Curve, cutBy: (Body, Body) -> Body?, skipStoppedFull: Boolean = false): Body? {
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
        if (pA.distanceTo(pB) <= fit.linear) return null
        val zs = (0..bevelSamples).map { i -> (curve.point(from + span * i / bevelSamples.toDouble()) - mid) dot travel }
        tryBevelOptions(on, Frame.fromZ(mid, travel), pA to pB, zs.min() to zs.max(), cutBy, skipStoppedFull)
    }
}

private fun ChamferCurveSweep.tryBevelOptions(
    on: Body,
    frame: Frame,
    contacts: Pair<Vec3, Vec3>,
    zRange: Pair<Double, Double>,
    cutBy: (Body, Body) -> Body?,
    skipStoppedFull: Boolean = false,
): Body? {
    val (zMin, zMax) = zRange
    val carry = max(size * two, max(zMax - zMin, fit.linear * ten) * half)
    val endModes = bevelEndModes()
    return bevelExtOptions().firstNotNullOfOrNull { ext ->
        val poly = sectionTriangle(frame, frame.origin, contacts, fit) { ext } ?: return@firstNotNullOfOrNull null
        // The ends that were left standing as a wall: they are however far the bevel goes the other way.
        val short = LinkedHashSet<Double>()
        val stoppedFull = skipStoppedFull && ext == size
        endModes.firstNotNullOfOrNull { mode ->
            val (stopLow, stopHigh) = mode
            if (isDuplicateBevel(stoppedFull, mode)) return@firstNotNullOfOrNull null
            val lo = zMin - bevelPad(stopLow, carry)
            val hi = zMax + bevelPad(stopHigh, carry)
            if (hi - lo <= fit.linear || lo in short || hi in short) return@firstNotNullOfOrNull null
            val (made, stands) = bevelExtrusion(frame, poly, lo, hi)?.let { bevelledBy(on, it, cutBy) }
                ?: return@firstNotNullOfOrNull null
            if (WedgeNames.EXTRUDED.low in stands) short += lo
            if (WedgeNames.EXTRUDED.high in stands) short += hi
            made?.takeIf(ctx::leavesNoWall)
        }
    }
}

private fun ChamferCurveSweep.bevelExtOptions(): List<Double> = if (ctx.convex) {
    listOf(size, max(size * bevelConvexShare, fit.linear * four))
} else {
    listOf(min(size * tightConcaveShare, fit.linear * twenty).coerceAtLeast(fit.linear * four))
}

private fun ChamferCurveSweep.bevelEndModes(): List<Pair<Boolean, Boolean>> = if (ctx.convex) {
    listOf(false to false, true to true, false to true, true to false)
} else {
    listOf(true to true)
}

private fun isDuplicateBevel(stoppedFull: Boolean, mode: Pair<Boolean, Boolean>): Boolean {
    val duplicate = stoppedFull && mode.first && mode.second
    if (duplicate) ChamferSweepWork.duplicateBevelSkips++
    return duplicate
}

private fun ChamferCurveSweep.bevelExtrusion(frame: Frame, poly: List<Vec2>, lo: Double, hi: Double): Body? = outcomeOf {
    val toolFrame = Frame(frame.origin + frame.z * lo, frame.x, frame.y)
    ctx.ended(Solids.extrude(Profile.polygon(poly), toolFrame, hi - lo, "${ctx.name}.chamfer", fit).orFail(), ctx.farWalls)
}.orNull()

/** [on] cut by the straight wedge [tool], and the names of its ends that stand as a wall: null and uncut where one is seen to before. */
private fun ChamferCurveSweep.bevelledBy(on: Body, tool: Body, cutBy: (Body, Body) -> Body?): Pair<Body?, List<String>> {
    val names = WedgeNames.EXTRUDED
    val seen = standing.of(on, tool, names)
    val made = if (seen.isEmpty()) outcomeOf { cutBy(on, tool) }.orNull() else null
    return made to seen + listOf(names.low, names.high).filter { end -> made != null && ctx.keepsEnd(made, end) }
}

private fun ChamferCurveSweep.bevelPad(stopped: Boolean, carry: Double): Double = when {
    !stopped -> carry
    ctx.farWalls.isEmpty() -> 0.0
    else -> size * quarter
}

private class CarryEnd(val free: Boolean, val vertex: Vertex, val speed: Double, val span: Double)

private class SweepJob(
    val curve: Curve,
    val sp: CurveSpan,
    free: Pair<Boolean, Boolean>,
    private val toolOf: (Double, Double) -> Body?,
    private val standingOf: (Body) -> List<String>,
    private val cutWith: (Body) -> WedgeCut,
) {
    val freeLow: Boolean = free.first
    val freeHigh: Boolean = free.second
    private val tools = LinkedHashMap<Pair<Double, Double>, Outcome<Body?>>()
    private val standings = LinkedHashMap<Pair<Double, Double>, List<String>>()
    private val cuts = LinkedHashMap<Pair<Double, Double>, Outcome<WedgeCut?>>()

    /** What the wedge from [low] to [high] cuts, cut once: several ways of ending it may come to the same length. */
    fun cut(low: Double, high: Double): WedgeCut? = cuts.getOrPut(low to high) { outcomeOf { tool(low, high)?.let(cutWith) } }.orFail()

    /** The wedge from [low] to [high], cut off at the walls. */
    fun tool(low: Double, high: Double): Body? = tools.getOrPut(low to high) { outcomeOf { toolOf(low, high) } }.orFail()

    /** Which ends of the wedge from [low] to [high] would stand as walls, checked once per extent. */
    fun standing(low: Double, high: Double): List<String> = standings.getOrPut(low to high) {
        tool(low, high)?.let(standingOf).orEmpty()
    }
}

/** What is [made] by cutting with [tool], the [lumps] that went, and whether it is [sound]. */
private class WedgeCut(val tool: Body, val made: Body, val lumps: List<Body>, sound: (Body) -> Boolean) {
    val sound: Boolean by lazy { sound(made) }
}

/**
 * The section, in [frame], of a wedge whose bevel runs between [sides], the edge at [mid], its corners turned the one way
 * round; it stands past the sides and the edge by what [overhang] gives for the edge's depth under the bevel. Null where flat.
 */
internal fun sectionTriangle(frame: Frame, mid: Vec3, sides: Pair<Vec3, Vec3>, fit: Tolerance, overhang: (Double) -> Double): List<Vec2>? {
    val (a, b, m) = Triple(sides.first, sides.second, mid).mapEach { p -> frame.toLocal(p).let { Vec2(it.x, it.y) } }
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
    val ext = overhang(abs(cross))
    val pts = listOf(a - dir * ext, b + dir * ext, m + nOut * (abs(cross) + ext))
    val area2 = (pts[1].x - pts[0].x) * (pts[2].y - pts[0].y) - (pts[1].y - pts[0].y) * (pts[2].x - pts[0].x)
    return if (area2 > 0.0) pts else listOf(pts[1], pts[0], pts[2])
}

/** The [wedge] of an edge that goes on so far past its low and its high end, which meet once they have gone [turnLeft] together. */
internal class OnwardWedges(val turnLeft: Double, val wedge: (Double, Double) -> Body?)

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
private data class JointEase(val from: Double, val to: Double, val low: Pair<Vec3, Vec3>?, val high: Pair<Vec3, Vec3>?) {
    private fun weights(t: Double): Pair<Double, Double> = ((t - from) / (to - from)).coerceIn(0.0, 1.0).let { (1.0 - it) to it }

    private fun moved(t: Double, own: Vec3, by: (Pair<Vec3, Vec3>) -> Vec3): Vec3 = weights(t).let { (atLow, atHigh) ->
        own + (low?.let(by)?.let { it * atLow } ?: Vec3.ZERO) + (high?.let(by)?.let { it * atHigh } ?: Vec3.ZERO)
    }

    fun point(t: Double, own: Vec3): Vec3 = moved(t, own) { it.first }

    fun travel(t: Double, own: Vec3): Vec3 = moved(t, own) { it.second }.normalized()
}

internal inline fun <T, R> Triple<T, T, T>.mapEach(of: (T) -> R): Triple<R, R, R> = Triple(of(first), of(second), of(third))

/** Whether the flat end [tag] of the wedge is left standing on [made]. */
internal fun CarriedChamferContext.keepsEnd(made: Body, tag: String): Boolean =
    made.facesSince(body).any { ask.isWall(it) && FaceName("$name.chamfer.$tag") in it.origins }

// One set of rails shares its sections by exact parameter, including the points used for slopes.
internal fun <T : Any> railSections(at: (Double) -> T): (Double) -> T {
    val known = LinkedHashMap<Double, T>()
    return { t -> known.getOrPut(t) { at(t) } }
}

/** Counted work done by [ChamferCurveSweep], deterministic on every machine. */
internal object ChamferSweepWork {
    @Volatile
    var contactSolves: Long = 0L

    @Volatile
    var runOutCalls: Long = 0L

    @Volatile
    var duplicateBevelSkips: Long = 0L

    @Volatile
    var turnedBackRetries: Long = 0L
}
