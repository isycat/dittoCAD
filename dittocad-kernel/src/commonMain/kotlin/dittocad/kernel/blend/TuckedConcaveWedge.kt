package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.runOnReach
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.meeting
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Concave rolling-ball fillet wedge whose two back faces tuck strictly inside [body] rather than running tangent
 * to the blended faces. Used when the standard coplanar-back wedge fails Boolean union on curved faces that meet
 * at a pinch or graze along the contact rails.
 */
internal class TuckedConcaveWedge(
    private val body: Body,
    private val rawBall: RollingBall,
    private val name: String,
    private val blendName: FaceName,
    private val tolerance: Tolerance,
) {
    private val quarter = 0.25
    private val half = 0.5
    private val three = 3
    private val threeD = 3.0
    private val four = 4
    private val fourD = 4.0
    private val sixD = 6.0
    private val eightD = 8.0
    private val tenth = 0.1
    private val bezierErrDenom = 27648.0
    private val maxArcSegs = 16
    private val stepMin = 1e-6
    private val stepMax = 1e-3
    private val lowCreaseDeg = 0.5
    private val highCreaseDeg = 10.0
    private val halfTurnDeg = 180.0

    private class SectionSample(val onFirst: Vec3, val onSecond: Vec3, val apex: Vec3)

    private class SpanEnd(val raw: Double, val trimmed: Double, val pinched: Boolean)

    private class ArcFrame(
        val cProj: Vec3,
        val ends: Pair<Vec3, Vec3>,
        val basis: Pair<Vec3, Vec3>,
        val radii: Pair<Double, Double>,
        val theta: Double,
    )

    private class FitGrid(val lo: Double, val hi: Double, val segs: Int, val vCount: Int, val vKnots: List<Double>, val midChord: Double)

    private class CapSpec(
        val at: Double,
        val sign: Double,
        val verts: Triple<Vertex, Vertex, Vertex>,
        val edges: List<Edge>,
        val tag: String,
    )

    fun build(): Body? {
        if (rawBall.convex || rawBall.edge.isClosed || rawBall.surface !is Pipe) return null
        stillWanted()
        val ball = extendedBall()
        val (rawLo, rawHi) = rawSpan(ball) ?: return null
        val mid = (rawLo + rawHi) * half
        val speedMid = ball.path.derivative(mid).length
        val minChord = fourD * sqrt(eightD * ball.size * tolerance.linear)
        val valid = rawHi > rawLo && (rawHi - rawLo) * speedMid > tolerance.linear && chordAt(ball, mid) >= minChord
        if (!valid) return null
        val loEnd = resolveEnd(ball, rawLo, mid, minChord, speedMid)
        val hiEnd = resolveEnd(ball, rawHi, mid, minChord, speedMid)
        return candidateSpans(ball, loEnd, hiEnd)
            .takeIf { hiEnd.trimmed - loEnd.trimmed > tolerance.linear / speedMid }
            ?.firstNotNullOfOrNull { (uLo, uHi) -> outcomeOf { trySpan(ball, uLo, uHi) }.orNull() }
    }

    private fun extendedBall(): RollingBall {
        val edge = rawBall.edge
        val hasBSpline = rawBall.first.surface is BSplineSurface || rawBall.second.surface is BSplineSurface
        if (!hasBSpline) return rawBall
        val reach = body.runOnReach(rawBall.size)
        val uses = body.facesOn(edge).map { face ->
            val extended = (face.surface as? BSplineSurface)?.runOnPastBorders(reach, tolerance) ?: face.surface
            val kept = if (extended === face.surface) face else Face(extended, face.forward, face.loops, face.name, face.origins)
            kept to face.loops.flatMap(Loop::coedges).first { it.edge === edge }
        }
        return outcomeOf { RollingBall(edge, uses, Section.Round(rawBall.size), name, tolerance) }.orNull() ?: rawBall
    }

    private fun rawSpan(ball: RollingBall): Pair<Double, Double>? {
        val path = ball.path
        val edge = ball.edge
        val s0 = path.parameter(edge.startVertex.position)
        val s1 = path.parameter(edge.endVertex.position)
        val period = path.period ?: return min(s0, s1) to max(s0, s1)
        val ahead = (path.parameter(edge.midpoint) - s0).mod(period) <= (s1 - s0).mod(period)
        val from = if (ahead) s0 else s1
        val to = from + (if (ahead) s1 - s0 else s0 - s1).mod(period)
        return (from to to).takeIf { to > from }
    }

    private fun foot(surface: Surface, point: Vec3): Vec3 = surface.point(surface.parameters(point))

    private fun chordAt(ball: RollingBall, u: Double): Double {
        val c = ball.path.point(u)
        return foot(ball.first.surface, c).distanceTo(foot(ball.second.surface, c))
    }

    private fun resolveEnd(ball: RollingBall, end: Double, mid: Double, minChord: Double, speedMid: Double): SpanEnd {
        if (chordAt(ball, end) >= minChord) return SpanEnd(end, end, pinched = false)
        val stepLimit = tolerance.linear / max(speedMid, 1.0)
        val (_, kept) = (0 until Double.SIZE_BITS).fold(end to mid) { (out, inside), _ ->
            if (abs(inside - out) <= stepLimit) {
                out to inside
            } else {
                val halfWay = (out + inside) * half
                if (chordAt(ball, halfWay) < minChord) halfWay to inside else out to halfWay
            }
        }
        return SpanEnd(end, kept, pinched = true)
    }

    private fun candidateSpans(ball: RollingBall, lo: SpanEnd, hi: SpanEnd): List<Pair<Double, Double>> {
        val path = ball.path
        val clamp = { u: Double ->
            val open = (path as? IntersectionCurve)?.takeIf { it.period == null }
            if (open != null) u.coerceIn(open.knots.first(), open.knots.last()) else u
        }
        val extend = { end: SpanEnd, sign: Double ->
            val speed = path.derivative(end.raw).length
            if (end.pinched || speed <= tolerance.linear) {
                end.trimmed
            } else {
                clamp(end.raw + sign * chordAt(ball, end.raw) * quarter / speed)
            }
        }
        val carried = extend(lo, -1.0) to extend(hi, 1.0)
        val trimmed = lo.trimmed to hi.trimmed
        return listOf(carried, trimmed).distinct()
    }

    private fun trySpan(ball: RollingBall, lo: Double, hi: Double): Body? {
        stillWanted()
        val wedge = buildWedge(ball, lo, hi) ?: return null
        val united = (Booleans.union(body, wedge, tolerance) as? Outcome.Done)?.value ?: return null
        return united.takeIf { validResult(it) }
    }

    private fun validResult(made: Body): Boolean {
        if (made.usesOf.values.any { it.size != 2 }) return false
        val exposedBack = made.faces.any {
            it.name.value.startsWith("$name.first") || it.name.value.startsWith("$name.second")
        }
        if (exposedBack || !withinBox(made)) return false
        val strict = BodyCheck.wholeSince(made, listOf(body), tolerance)
        val meet = tolerance.meeting(body)
        val relaxed = !strict && meet.linear > tolerance.linear && BodyCheck.wholeSince(made, listOf(body), meet)
        return (strict || relaxed) && !hasNewCrease(made)
    }

    private fun withinBox(made: Body): Boolean {
        val was = body.extent
        val margin = tolerance.linear + body.strayMost
        val added = made.descent?.takeIf { it.from === body.answers }?.added ?: return true
        val facesIn = added.all { was.contains(it.bounds.min, rawBall.size) && was.contains(it.bounds.max, rawBall.size) }
        return facesIn && added.flatMap { it.edges }.distinct().all {
            was.contains(it.startVertex.position, margin) &&
                was.contains(it.endVertex.position, margin) &&
                was.contains(it.midpoint, margin)
        }
    }

    private fun hasNewCrease(after: Body): Boolean {
        val minCos = cos(highCreaseDeg * PI / halfTurnDeg)
        val maxCos = cos(lowCreaseDeg * PI / halfTurnDeg)
        val added = after.descent?.takeIf { it.from === body.answers }?.added
            ?: after.facesSince(body).filter { body.faceNamed(it.name) == null }
        return added.any { face ->
            face.edges.any { edge ->
                if (edge in body.usesOf) return@any false
                val pair = after.facesOn(edge)
                if (pair.size != 2) return@any false
                val at = edge.midpoint
                val dot = abs((pair[0].normalAt(at) dot pair[1].normalAt(at)).coerceIn(-1.0, 1.0))
                dot > minCos && dot < maxCos
            }
        }
    }

    private fun buildWedge(ball: RollingBall, lo: Double, hi: Double): Body? {
        val grid = makeGrid(ball, lo, hi) ?: return null
        val allRails = fitRails(ball, grid) ?: return null
        return assembleWedge(ball, grid, allRails.dropLast(1), allRails.last())
    }

    private fun makeGrid(ball: RollingBall, lo: Double, hi: Double): FitGrid? {
        val midU = (lo + hi) * half
        val midC = ball.path.point(midU)
        val midT = ball.path.derivative(midU).takeIf { it.length > tolerance.linear }?.normalized() ?: return null
        val midA = foot(ball.first.surface, midC)
        val midB = foot(ball.second.surface, midC)
        val midChord = midA.distanceTo(midB)
        val rA = (midA - midC).let { it - midT * (it dot midT) }
        val rB = (midB - midC).let { it - midT * (it dot midT) }
        val radiiOk = midChord > tolerance.linear && rA.length > tolerance.linear && rB.length > tolerance.linear
        val midTheta = if (radiiOk) acos((rA.normalized() dot rB.normalized()).coerceIn(-1.0, 1.0)) else 0.0
        if (midTheta <= tolerance.angular) return null
        val maxAlpha = (tolerance.linear * tenth * bezierErrDenom / max(ball.size, tolerance.linear)).pow(1.0 / sixD)
        val segs = ceil(midTheta / max(maxAlpha, tolerance.angular)).toInt().coerceIn(2, maxArcSegs)
        val vCount = three * segs + 1
        val vKnots = buildList(vCount + four) {
            repeat(four) { add(0.0) }
            for (k in 1 until segs) {
                val kv = k.toDouble() / segs
                repeat(three) { add(kv) }
            }
            repeat(four) { add(1.0) }
        }
        return FitGrid(lo, hi, segs, vCount, vKnots, midChord)
    }

    private fun sectionAt(ball: RollingBall, u: Double, midChord: Double): SectionSample? {
        val c = ball.path.point(u)
        val pA = foot(ball.first.surface, c)
        val pB = foot(ball.second.surface, c)
        val mid = (pA + pB) * half
        val inward = mid - c
        if (inward.length <= tolerance.linear) return null
        val depth = max(pA.distanceTo(pB) * half, midChord * quarter)
        return SectionSample(pA, pB, mid + inward.normalized() * depth)
    }

    private fun arcAndApexAt(ball: RollingBall, u: Double, grid: FitGrid): Pair<List<Vec3>, Vec3>? {
        stillWanted()
        val al = ball.path.derivative(u).takeIf { it.length > tolerance.linear }?.normalized() ?: return null
        val sample = sectionAt(ball, u, grid.midChord) ?: return null
        return buildArcFrame(ball.path.point(u), al, sample)?.let { frame ->
            sampleBezierArc(frame, grid.segs) to sample.apex
        }
    }

    private fun buildArcFrame(c: Vec3, al: Vec3, sample: SectionSample): ArcFrame? {
        val nRaw = (sample.onSecond - sample.onFirst) cross (sample.apex - sample.onFirst)
        if (nRaw.length <= tolerance.angular) return null
        val nPlane = (if ((nRaw dot al) >= 0.0) nRaw else -nRaw).normalized()
        val cProj = c - nPlane * ((c - sample.onFirst) dot nPlane)
        val rA = sample.onFirst - cProj
        val rB = sample.onSecond - cProj
        if (rA.length <= tolerance.linear || rB.length <= tolerance.linear) return null
        val e1 = rA / rA.length
        val uB = rB / rB.length
        val cosT = (e1 dot uB).coerceIn(-1.0, 1.0)
        val theta = acos(cosT)
        val e2Raw = uB - e1 * cosT
        return if (theta > tolerance.angular && e2Raw.length > tolerance.angular) {
            ArcFrame(cProj, sample.onFirst to sample.onSecond, e1 to e2Raw.normalized(), rA.length to rB.length, theta)
        } else {
            null
        }
    }

    private fun sampleBezierArc(frame: ArcFrame, segs: Int): List<Vec3> {
        val (pA, pB) = frame.ends
        val (e1, e2) = frame.basis
        val (lenA, lenB) = frame.radii
        val alpha = frame.theta / segs
        val kScale = (fourD / threeD) * tan(alpha / fourD)
        val pts = ArrayList<Vec3>(three * segs + 1)
        for (s in 0 until segs) {
            val f0 = s.toDouble() / segs
            val f1 = (s + 1).toDouble() / segs
            val a0 = s * alpha
            val a1 = (s + 1) * alpha
            val rad0 = lenA * (1.0 - f0) + lenB * f0
            val rad1 = lenA * (1.0 - f1) + lenB * f1
            val q0 = if (s == 0) pA else frame.cProj + (e1 * cos(a0) + e2 * sin(a0)) * rad0
            val q3 = if (s == segs - 1) pB else frame.cProj + (e1 * cos(a1) + e2 * sin(a1)) * rad1
            val t0 = -e1 * sin(a0) + e2 * cos(a0)
            val t1 = -e1 * sin(a1) + e2 * cos(a1)
            if (s == 0) pts += q0
            pts += q0 + t0 * (kScale * rad0)
            pts += q3 - t1 * (kScale * rad1)
            pts += q3
        }
        return pts
    }

    private fun fitRails(ball: RollingBall, grid: FitGrid): List<BSplineCurve>? {
        val span = grid.hi - grid.lo
        val speedMid = ball.path.derivative((grid.lo + grid.hi) * half).length
        val cache = LinkedHashMap<Double, Pair<List<Vec3>, Vec3>?>()
        val evalAt = { u: Double -> cache.getOrPut(u) { arcAndApexAt(ball, u, grid) } }
        val lowSample = evalAt(grid.lo) ?: return null
        if (evalAt((grid.lo + grid.hi) * half) == null || evalAt(grid.hi) == null) return null
        val h = span * sqrt(tolerance.linear / max(span * speedMid, 1.0)).coerceIn(stepMin, stepMax)
        var broken = false
        val evalPoint = { u: Double, j: Int ->
            val got = evalAt(u)
            if (got == null) {
                broken = true
                if (j < grid.vCount) lowSample.first[j] else lowSample.second
            } else if (j < grid.vCount) {
                got.first[j]
            } else {
                got.second
            }
        }
        val deriv = { u: Double, j: Int ->
            val a = max(grid.lo, u - h)
            val b = min(grid.hi, u + h)
            (evalPoint(b, j) - evalPoint(a, j)) / (b - a)
        }
        val specs = (0..grid.vCount).map { j -> ({ u: Double -> evalPoint(u, j) }) to ({ u: Double -> deriv(u, j) }) }
        val rails = hermitesThrough(specs, grid.lo, grid.hi, tolerance.linear * half)
        return rails.takeUnless { broken }
    }

    private class EndEdges(val lo1: Edge, val lo2: Edge, val hi1: Edge, val hi2: Edge)

    private fun buildEndEdges(loVerts: Triple<Vertex, Vertex, Vertex>, hiVerts: Triple<Vertex, Vertex, Vertex>): EndEdges? {
        val built = listOfNotNull(
            lineEdge(loVerts.first, loVerts.third),
            lineEdge(loVerts.second, loVerts.third),
            lineEdge(hiVerts.first, hiVerts.third),
            lineEdge(hiVerts.second, hiVerts.third),
        )
        return built.takeIf { it.size == four }?.let { EndEdges(it[0], it[1], it[2], it[three]) }
    }

    private fun assembleWedge(ball: RollingBall, grid: FitGrid, arcRails: List<BSplineCurve>, apexRail: BSplineCurve): Body? {
        val uKnots = arcRails.first().knots
        val blendNet = arcRails.first().points.indices.map { i -> arcRails.map { it.points[i] } }
        val midU = (grid.lo + grid.hi) * half
        val midSample = sectionAt(ball, midU, grid.midChord)
        val finite = midSample != null && blendNet.all { row -> row.all(::isFinite) } && apexRail.points.all(::isFinite)
        if (!finite) return null
        val blendSurf = BSplineSurface(three, three, uKnots, grid.vKnots, blendNet)
        val linKnots = listOf(0.0, 0.0, 1.0, 1.0)
        val back1Surf = BSplineSurface(three, 1, uKnots, linKnots, arcRails.first().points.zip(apexRail.points) { a, b -> listOf(a, b) })
        val back2Surf = BSplineSurface(three, 1, uKnots, linKnots, arcRails.last().points.zip(apexRail.points) { a, b -> listOf(a, b) })
        val firstRail = arcRails.first()
        val lastRail = arcRails.last()
        val loVerts = Triple(Vertex(firstRail.point(grid.lo)), Vertex(lastRail.point(grid.lo)), Vertex(apexRail.point(grid.lo)))
        val hiVerts = Triple(Vertex(firstRail.point(grid.hi)), Vertex(lastRail.point(grid.hi)), Vertex(apexRail.point(grid.hi)))
        val ends = buildEndEdges(loVerts, hiVerts) ?: return null
        val onFirst = Edge(arcRails.first(), grid.lo, grid.hi, loVerts.first, hiVerts.first)
        val onSecond = Edge(arcRails.last(), grid.lo, grid.hi, loVerts.second, hiVerts.second)
        val apexEdge = Edge(apexRail, grid.lo, grid.hi, loVerts.third, hiVerts.third)
        val lowArc = Edge(BSplineCurve(three, grid.vKnots, blendNet.first()), 0.0, 1.0, loVerts.first, loVerts.second)
        val highArc = Edge(BSplineCurve(three, grid.vKnots, blendNet.last()), 0.0, 1.0, hiVerts.first, hiVerts.second)
        val centroid = (midSample.onFirst + midSample.onSecond + midSample.apex) / threeD
        val blendFwd = (blendSurf.normal(Vec2(midU, half)) dot (ball.path.point(midU) - blendSurf.point(Vec2(midU, half)))) > 0.0
        val across = { one: Edge, other: Edge -> other.curve.point(other.parameterOf(one.midpoint)) - one.midpoint }
        val blendLoop = orientedLoop(listOf(onFirst, highArc, onSecond, lowArc), blendSurf, blendFwd, onFirst, across(onFirst, onSecond))
        val probe = Vec2(midU, half) to centroid
        val back1 = orientSide(back1Surf, probe, listOf(apexEdge, ends.hi1, onFirst, ends.lo1), blendLoop to onFirst, "$name.first")
        val back2 = orientSide(back2Surf, probe, listOf(apexEdge, ends.hi2, onSecond, ends.lo2), blendLoop to onSecond, "$name.second")
        val loCap = capFace(ball, CapSpec(grid.lo, -1.0, loVerts, listOf(lowArc, ends.lo1, ends.lo2), "low"), blendLoop, lowArc)
        val hiCap = capFace(ball, CapSpec(grid.hi, 1.0, hiVerts, listOf(highArc, ends.hi1, ends.hi2), "high"), blendLoop, highArc)
        val built = if (loCap != null && hiCap != null) {
            Body(listOf(Face(blendSurf, blendFwd, listOf(blendLoop), blendName), back1, back2, loCap, hiCap))
        } else {
            null
        }
        return built?.takeIf { body ->
            val nonDegen = body.edges.all { e ->
                val d0 = e.curve.derivative(e.start).length
                val d1 = e.curve.derivative(e.end).length
                d0 > tolerance.linear && d1 > tolerance.linear && d0.isFinite() && d1.isFinite()
            }
            nonDegen && BodyCheck.findings(body, tolerance).isEmpty()
        }
    }

    private fun isFinite(p: Vec3): Boolean = p.x.isFinite() && p.y.isFinite() && p.z.isFinite()

    private fun lineEdge(a: Vertex, b: Vertex): Edge? {
        val len = a.position.distanceTo(b.position)
        if (len <= tolerance.linear) return null
        return Edge(Line(a.position, (b.position - a.position) / len), 0.0, len, a, b)
    }

    private fun orientOpposite(edges: List<Edge>, blendLoop: Loop, shared: Edge): Loop {
        val loop = Loop(walk(edges.first().startVertex, edges))
        val sharedFwd = blendLoop.coedges.first { it.edge === shared }.forward
        return if (loop.coedges.first { it.edge === shared }.forward != sharedFwd) loop else loop.reversed()
    }

    private fun orientSide(surf: Surface, probe: Pair<Vec2, Vec3>, edges: List<Edge>, shared: Pair<Loop, Edge>, fname: String): Face {
        val (uv, centroid) = probe
        val fwd = (surf.normal(uv) dot (surf.point(uv) - centroid)) > 0.0
        return Face(surf, fwd, listOf(orientOpposite(edges, shared.first, shared.second)), FaceName(fname))
    }

    private fun capFace(ball: RollingBall, spec: CapSpec, blendLoop: Loop, shared: Edge): Face? {
        val (vA, vB, vApex) = spec.verts
        val nRaw = (vB.position - vA.position) cross (vApex.position - vA.position)
        if (nRaw.length <= tolerance.angular) return null
        val dir = ball.path.derivative(spec.at) * spec.sign
        val n = (if ((nRaw dot dir) > 0.0) nRaw else -nRaw).normalized()
        val loop = orientOpposite(spec.edges, blendLoop, shared)
        return Face(Plane(Frame.fromZ(vA.position, n)), true, listOf(loop), FaceName("$name.${spec.tag}"))
    }
}
