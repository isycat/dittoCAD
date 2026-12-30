package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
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

internal class CarriedPipeWedge(
    private val ball: RollingBall,
    private val name: String,
    private val blendName: FaceName,
    private val tolerance: Tolerance,
    private val useSpline: Boolean,
    private val pastBorders: Boolean = false,
) {
    private val edge = ball.edge
    private val size = ball.size
    private val path = ball.path
    private val convex = ball.convex
    private val quarter = 0.25
    private val half = 0.5
    private val two = 2.0
    private val three = 3
    private val four = 4
    private val fourD = 4.0
    private val threeD = 3.0
    private val sixD = 6.0
    private val tenth = 0.1
    private val bezierErrDenom = 27648.0
    private val maxArcSegs = 16
    private val projectSteps = 8
    private val stepMin = 1e-6
    private val stepMax = 1e-3
    private val innerChecks = listOf(0.25, 0.5, 0.75)
    private val railChecks = listOf(0.25, 0.5, 0.75, 1.0)

    /** The nearest point to [centre] on [surface], past its border on its slope there carried on. */
    private fun footOn(surface: Surface, centre: Vec3): Vec3 {
        val nearest = surface.parameters(centre)
        return if (!pastBorders || surface.beyond(centre, nearest) <= tolerance.linear) {
            surface.point(nearest)
        } else {
            centre - surface.gradient(centre) * surface.signedDistance(centre)
        }
    }

    /** Where the ball centred at [centre] touches [face], or the edge of it the ball turns on. */
    private fun touchOn(face: Face, centre: Vec3): Vec3 = ball.turnedAt(face, centre) ?: footOn(face.surface, centre)

    private fun contactPoint(contact: Curve, face: Face, at: Double, centre: Vec3): Vec3 = ball.turnedAt(face, centre)
        ?: if (!useSpline && contact is ContactCurve && contact.spine === path) contact.point(at) else footOn(face.surface, centre)

    private fun sideForward(face: Face): Boolean = face.forward == convex

    /**
     * One section of the wedge, where the ball's centre is at [at] of its path, or, ended through the [corner] the edge
     * ends at, the flat one through that and the ball's two contacts there.
     */
    private inner class Cut(val at: Double, corner: Vec3? = null) {
        val centre = path.point(at)
        val along = path.derivative(at).normalized()
        val onFirst = Vertex(contactPoint(ball.firstContact, ball.first, at, centre))
        val onSecond = Vertex(contactPoint(ball.secondContact, ball.second, at, centre))
        val apex = Vertex(corner ?: apexOf(centre, along, onFirst.position, onSecond.position))
        val capOrigin: Vec3
        val capAxis: Vec3

        init {
            val offA = abs((onFirst.position - centre) dot along)
            val offB = abs((onSecond.position - centre) dot along)
            val plane = if (corner != null || max(offA, offB) > tolerance.linear * quarter) tiltedCapPlane() else null
            capOrigin = plane?.first ?: centre
            capAxis = plane?.second ?: along
        }

        private fun tiltedCapPlane(): Pair<Vec3, Vec3>? {
            val rawN = (onSecond.position - onFirst.position) cross (apex.position - onFirst.position)
            val n = rawN.takeIf { it.length > tolerance.linear * tolerance.linear }?.normalized() ?: return null
            val oriented = if ((n dot along) >= 0.0) n else -n
            return if ((oriented dot along) > quarter) onFirst.position to oriented else null
        }

        val arc: Edge by lazy {
            along(Circle(Frame.fromZ(centre, along, onFirst.position - centre), size), onFirst, onSecond, apex.position)
        }
        val sideFirst: Edge by lazy { across(ball.first.surface, onFirst, centre, along) }
        val sideSecond: Edge by lazy { across(ball.second.surface, onSecond, centre, along) }
        val sideFirstTilted: Edge by lazy { across(ball.first.surface, onFirst, capOrigin, capAxis) }
        val sideSecondTilted: Edge by lazy { across(ball.second.surface, onSecond, capOrigin, capAxis) }

        private fun across(surface: Surface, contact: Vertex, origin: Vec3, axis: Vec3): Edge {
            val middle = (contact.position + apex.position) * half
            return along(sectionOf(surface, Plane(Frame.fromZ(origin, axis)), contact.position, apex.position), contact, apex, middle)
        }

        val isTilted: Boolean get() = capOrigin !== centre
        val capArc: Edge by lazy {
            if (isTilted && ball.surface is Pipe) {
                pipePlaneSection(ball.surface, Plane(Frame.fromZ(capOrigin, capAxis)), onFirst, onSecond, tolerance) ?: arc
            } else {
                arc
            }
        }
        val capSideFirst: Edge get() = if (isTilted) sideFirstTilted else sideFirst
        val capSideSecond: Edge get() = if (isTilted) sideSecondTilted else sideSecond

        fun cap(sign: Double, tag: String): Face {
            val flat = Plane(Frame.fromZ(capOrigin, capAxis * sign))
            val inward = apex.position - capArc.midpoint
            val loop = orientedLoop(listOf(capArc, capSideFirst, capSideSecond), flat, true, capArc, inward)
            return Face(flat, true, listOf(loop), FaceName("$name.$tag"))
        }
    }

    /** The wedge between the sections at [from] and [to] of the path, ended flat at both, through the edge's own ends where those are its [corners]. */
    fun wedge(from: Double, to: Double, corners: Pair<Vec3, Vec3>? = null): Body {
        if (useSpline && ball.surface is Pipe) {
            return outcomeOf { bsplinePipeWedge(from, to) }.orNull() ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a spline pipe wedge could not be fitted along this fillet",
                listOf(edge.midpoint),
                listOf(ball.first.name, ball.second.name),
            )
        }
        val (low, high) = Cut(from, corners?.first) to Cut(to, corners?.second)
        val middle = Cut((from + to) * half)
        val contactEdge = { contact: Curve, lowV: Vertex, highV: Vertex, midP: Vec3 ->
            if (contact is ContactCurve && contact.spine === path) {
                Edge(contact, from, to, lowV, highV)
            } else {
                along(contact, lowV, highV, midP)
            }
        }
        val onFirst = contactEdge(ball.firstContact, low.onFirst, high.onFirst, middle.onFirst.position)
        val onSecond = contactEdge(ball.secondContact, low.onSecond, high.onSecond, middle.onSecond.position)
        val meeting = if (corners != null) edge.curve else meetingThrough(from, to, low.apex.position, high.apex.position)
        val apex = along(meeting, low.apex, high.apex, middle.apex.position)
        val across = { one: Edge, other: Edge -> other.curve.point(other.parameterOf(one.midpoint)) - one.midpoint }
        val blendEdges = listOf(onFirst, high.capArc, onSecond, low.capArc)
        val blendLoop = orientedLoop(blendEdges, ball.surface, false, onFirst, across(onFirst, onSecond))
        val blend = Face(ball.surface, false, listOf(blendLoop), blendName)
        val side = { face: Face, contact: Edge, lowSide: Edge, highSide: Edge, tag: String ->
            val forward = sideForward(face)
            val loop = orientedLoop(listOf(apex, highSide, contact, lowSide), face.surface, forward, contact, across(contact, apex))
            Face(face.surface, forward, listOf(loop), FaceName("$name.$tag"))
        }
        return Body(
            listOf(
                blend,
                side(ball.first, onFirst, low.capSideFirst, high.capSideFirst, "first"),
                side(ball.second, onSecond, low.capSideSecond, high.capSideSecond, "second"),
                low.cap(-1.0, "low"),
                high.cap(1.0, "high"),
            ),
        )
    }

    /** The wedge all the way round a closed path: three bands. */
    fun ring(): Body {
        val (onFirst, onSecond, apex) = Triple(closed(ball.firstContact), closed(ball.secondContact), closed(meetingRound()))
        val across = { one: Edge, other: Edge -> other.curve.point(other.curve.parameter(one.midpoint)) - one.midpoint }
        val band = { surface: Surface, forward: Boolean, one: Edge, other: Edge, named: FaceName ->
            val loops = listOf(one to other, other to one).map { (rim, opposite) ->
                orientedLoop(listOf(rim), surface, forward, rim, across(rim, opposite))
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

    private fun closed(curve: Curve): Edge {
        val vertex = Vertex(curve.point(0.0))
        return Edge(curve, 0.0, checkNotNull(curve.period), vertex, vertex)
    }

    /** Where the two faces' surfaces meet all the way round: along the edge's own curve only where that lies on both past the edge too. */
    private fun meetingRound(): Curve {
        val whole = edge.isClosed || railChecks.map { edge.curve.point(checkNotNull(edge.curve.period) * it) }.all { p ->
            listOf(ball.first, ball.second).all { abs(it.surface.signedDistance(p)) <= tolerance.linear }
        }
        if (whole) return edge.curve
        val around = (path as? IntersectionCurve)?.knots.orEmpty().map { Cut(it).apex.position }
        return around.takeIf { it.isNotEmpty() }
            ?.let { branchNear(ball.first.surface, ball.second.surface, edge.midpoint, Aabb.of(it).grown(size)) }
            ?.takeIf { it.period != null }
            ?: noSection(edge.midpoint)
    }

    /** Where the two faces' surfaces meet in the plane through [centre] square to [along]. */
    private fun apexOf(centre: Vec3, along: Vec3, onFirst: Vec3, onSecond: Vec3): Vec3 {
        val (a, b) = (onFirst - centre) / size to (onSecond - centre) / size
        val denom = 1.0 + (a dot b)
        val start = if (denom > tolerance.angular) centre + (a + b) * (size / denom) else (onFirst + onSecond) * half
        val surfaces = ball.first.surface to ball.second.surface
        val plane = centre to along
        val settled = tolerance.linear * stepMax
        val (firstTry, firstGap) = settleApex(start, surfaces, plane, tolerance, settled)
        if (firstGap <= tolerance.linear) return firstTry
        val (secondTry, secondGap) = settleApex(edge.curve.point(edge.curve.parameter(centre)), surfaces, plane, tolerance, settled)
        if (secondGap <= tolerance.linear) return secondTry
        fail(
            FailureKind.INVALID_INPUT,
            "the fillet's ball does not fit between ${ball.first.name} and ${ball.second.name} all along the edge",
            listOf(centre),
            listOf(ball.first.name, ball.second.name),
        )
    }

    /**
     * The curve the two faces' surfaces meet in through [fromPt] and [toPt]: the edge's own where it reaches them,
     * else, the wedge carried past the edge's ends, their meeting followed on out there.
     */
    private fun meetingThrough(from: Double, to: Double, fromPt: Vec3, toPt: Vec3): Curve {
        val t0 = edge.curve.parameter(fromPt)
        val t1 = edge.curve.parameter(toPt)
        val tightEdge = edge.curve.point(t0).distanceTo(fromPt) + edge.curve.point(t1).distanceTo(toPt) <= tolerance.linear * two &&
            innerChecks.all { frac ->
                val p = edge.curve.point(t0 + (t1 - t0) * frac)
                abs(ball.first.surface.signedDistance(p)) <= tolerance.linear &&
                    abs(ball.second.surface.signedDistance(p)) <= tolerance.linear
            }
        if (tightEdge) return edge.curve
        val region = Aabb(fromPt, fromPt).including(toPt).including(edge.midpoint).grown(size)
        val meeting = intersect(ball.first.surface, ball.second.surface, tolerance, region)
        val curves = (meeting as? SurfaceIntersection.Curves)?.curves.orEmpty()
        return bestCurveThrough(curves, fromPt, toPt, tolerance.linear * two)
            ?: fittedMeeting(from, to, fromPt, toPt)
            ?: noSection(fromPt)
    }

    private fun fittedMeeting(from: Double, to: Double, fromPt: Vec3, toPt: Vec3): Curve? {
        val lo = min(from, to)
        val hi = max(from, to)
        val span = hi - lo
        val speedMid = path.derivative((lo + hi) * half).length
        if (span <= 0.0 || span * speedMid <= tolerance.linear) return null
        val cache = LinkedHashMap<Double, Vec3?>()
        val evalApex = { t: Double ->
            cache.getOrPut(t) {
                stillWanted()
                outcomeOf {
                    val c = path.point(t)
                    apexOf(c, path.derivative(t).normalized(), touchOn(ball.first, c), touchOn(ball.second, c))
                }.orNull()
            }
        }
        if (innerChecks.any { evalApex(lo + span * it) == null }) return null
        val h = span * sqrt(tolerance.linear / max(span * speedMid, 1.0)).coerceIn(stepMin, stepMax)
        var broken = false
        val pt = { t: Double ->
            when {
                t <= lo -> if (from <= to) fromPt else toPt
                t >= hi -> if (from <= to) toPt else fromPt
                else -> evalApex(t) ?: run {
                    broken = true
                    fromPt
                }
            }
        }
        val dv = { t: Double ->
            val a = max(lo, t - h)
            val b = min(hi, t + h)
            val raw = (pt(b) - pt(a)) / (b - a)
            val p = pt(t)
            val n1 = ball.first.surface.normal(ball.first.surface.parameters(p))
            val n2 = ball.second.surface.normal(ball.second.surface.parameters(p))
            val tang = n1 cross n2
            if (tang.length > tolerance.angular) {
                val u = tang.normalized()
                u * (raw dot u)
            } else {
                raw
            }
        }
        val curve = hermitesThrough(listOf(pt to dv), lo, hi, tolerance.linear).single()
        val endErr = curve.point(lo).distanceTo(pt(lo)) + curve.point(hi).distanceTo(pt(hi))
        return curve.takeIf { !broken && endErr <= tolerance.linear * two }
    }

    /** The curve [surface] is cut in by [plane] that passes [from] and [to]. */
    private fun sectionOf(surface: Surface, plane: Plane, from: Vec3, to: Vec3): Curve {
        if (surface is Plane) return Line(from, (to - from).normalized())
        val region = Aabb(from, from).including(to).grown(size)
        val curves = (intersect(surface, plane, tolerance, region) as? SurfaceIntersection.Curves)?.curves.orEmpty()
        return bestCurveThrough(curves, from, to, tolerance.linear * two)
            ?: fittedSection(surface, plane, from, to)
            ?: noSection(from)
    }

    private fun projectOntoSection(surface: Surface, plane: Plane, seed: Vec3): Vec3? {
        val nP = plane.frame.z
        val p0 = plane.frame.origin
        val tight = tolerance.linear * tenth
        var q = seed
        var bestErr = Double.POSITIVE_INFINITY
        repeat(projectSteps * two.toInt()) {
            val uv = surface.parameters(q)
            val nS = surface.normal(uv)
            val f1 = (q - surface.point(uv)) dot nS
            val f2 = (q - p0) dot nP
            val err = max(abs(f1), abs(f2))
            if (err <= tight || (err >= bestErr && err <= tolerance.linear)) return q
            bestErr = min(bestErr, err)
            val d = nS dot nP
            val det = 1.0 - d * d
            if (det <= tolerance.angular * tolerance.angular) return null
            q -= nS * ((f1 - d * f2) / det) + nP * ((f2 - d * f1) / det)
        }
        val errS = surface.point(surface.parameters(q)).distanceTo(q)
        val errP = abs((q - p0) dot nP)
        val limit = tolerance.linear * fourD
        return q.takeIf { errS <= limit && errP <= limit }
    }

    private fun fittedSection(surface: Surface, plane: Plane, from: Vec3, to: Vec3): Curve? {
        val chord = to - from
        val len = chord.length
        if (len <= tolerance.linear) return null
        val p0 = projectOntoSection(surface, plane, from) ?: from
        val p1 = projectOntoSection(surface, plane, to) ?: to
        val d0 = from - p0
        val d1 = to - p1
        val corr = d1 - d0
        val cache = LinkedHashMap<Double, Vec3?>()
        val ptAt = { s: Double ->
            cache.getOrPut(s) {
                stillWanted()
                when {
                    s <= 0.0 -> from
                    s >= 1.0 -> to
                    else -> projectOntoSection(surface, plane, from + chord * s)?.let { it + d0 * (1.0 - s) + d1 * s }
                }
            }
        }
        if (innerChecks.any { ptAt(it) == null }) return null
        val h = sqrt(tolerance.linear / max(len, 1.0)).coerceIn(stepMin, stepMax)
        var broken = false
        val pt = { s: Double ->
            ptAt(s) ?: run {
                broken = true
                from + chord * s
            }
        }
        val dv = { s: Double ->
            val p = pt(s)
            val nS = surface.normal(surface.parameters(p))
            val tang = nS cross plane.frame.z
            if (tang.length > tolerance.angular) {
                val u = tang.normalized()
                val speed = chord dot u
                if (abs(speed) > tolerance.linear) {
                    u * speed + corr
                } else {
                    val a = max(0.0, s - h)
                    val b = min(1.0, s + h)
                    u * (((pt(b) - pt(a)) / (b - a)) dot u)
                }
            } else {
                val a = max(0.0, s - h)
                val b = min(1.0, s + h)
                (pt(b) - pt(a)) / (b - a)
            }
        }
        val curve = hermitesThrough(listOf(pt to dv), 0.0, 1.0, tolerance.linear).single()
        val endErr = curve.point(0.0).distanceTo(from) + curve.point(1.0).distanceTo(to)
        return curve.takeIf { !broken && endErr <= tolerance.linear * two }
    }

    private fun noSection(at: Vec3): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a fillet's section does not cross a face in one curve",
        listOf(at),
    )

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

    /** Exact tensor-product cubic B-spline representation of a rolling-ball pipe wedge over [from]..[to]. */
    private fun bsplinePipeWedge(from: Double, to: Double): Body? {
        val lo = min(from, to)
        val hi = max(from, to)
        val span = hi - lo
        val speedMid = path.derivative((lo + hi) * half).length
        if (span <= 0.0 || span * speedMid <= tolerance.linear) return null
        val (low, high) = Cut(lo) to Cut(hi)
        val middle = Cut((lo + hi) * half)
        return pipeArcSegments(middle)?.let { segs ->
            val grid = ArcGrid(lo, span, segs, low.capAxis - low.along, high.capAxis - high.along)
            fitPipeRails(grid, lo, hi, speedMid)?.let { rails ->
                assemblePipeWedge(lo, hi, Triple(low, high, middle), pipeArcKnots(segs, grid.vCount), rails)
            }
        }
    }

    private fun pipeArcSegments(middle: Cut): Int? {
        val midEA = (middle.onFirst.position - middle.centre).let { it - middle.along * (it dot middle.along) }
        val midEB = (middle.onSecond.position - middle.centre).let { it - middle.along * (it dot middle.along) }
        if (midEA.length <= tolerance.linear || midEB.length <= tolerance.linear) return null
        val midTheta = acos((midEA.normalized() dot midEB.normalized()).coerceIn(-1.0, 1.0))
        if (midTheta <= tolerance.angular) return null
        // Cubic Bezier circular arc radial error is size * alpha^6 / 27648; stay well below tolerance.linear.
        val maxAlpha = (tolerance.linear * tenth * bezierErrDenom / max(size, tolerance.linear)).pow(1.0 / sixD)
        return ceil(midTheta / max(maxAlpha, tolerance.angular)).toInt().coerceIn(2, maxArcSegs)
    }

    private fun pipeArcKnots(segs: Int, vCount: Int): List<Double> = buildList(vCount + four) {
        repeat(four) { add(0.0) }
        for (k in 1 until segs) {
            val kv = k.toDouble() / segs
            repeat(three) { add(kv) }
        }
        repeat(four) { add(1.0) }
    }

    private fun pipeArcPoints(u: Double, grid: ArcGrid): List<Vec3>? {
        stillWanted()
        val frame = buildArcFrame(u, grid) ?: return null
        return sampleBezierArc(frame, grid.segs)
    }

    private fun buildArcFrame(u: Double, grid: ArcGrid): ArcFrame? {
        val c = path.point(u)
        val rawT = path.derivative(u)
        val pA = touchOn(ball.first, c)
        val pB = touchOn(ball.second, c)
        val chord = pB - pA
        if (rawT.length <= 0.0 || chord.length <= tolerance.linear) return null
        val al = rawT.normalized()
        val f = ((u - grid.lo) / grid.span).coerceIn(0.0, 1.0)
        val nRaw = al + grid.deltaLow * ((1.0 - f) * (1.0 - f)) + grid.deltaHigh * (f * f)
        val chordDir = chord / chord.length
        val nProj = nRaw - chordDir * (nRaw dot chordDir)
        val nPlane = if (nProj.length > tolerance.angular) nProj.normalized() else al
        val cProj = c - nPlane * ((c - pA) dot nPlane)
        val rA = pA - cProj
        val rB = pB - cProj
        if (rA.length <= tolerance.linear || rB.length <= tolerance.linear) return null
        val e1 = rA / rA.length
        val uB = rB / rB.length
        val cosT = (e1 dot uB).coerceIn(-1.0, 1.0)
        val theta = acos(cosT)
        val e2Raw = uB - e1 * cosT
        return if (theta > tolerance.angular && e2Raw.length > tolerance.angular) {
            ArcFrame(cProj, pA to pB, e1 to e2Raw.normalized(), rA.length to rB.length, theta)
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

    private fun fitPipeRails(grid: ArcGrid, lo: Double, hi: Double, speedMid: Double): List<BSplineCurve>? {
        val cache = LinkedHashMap<Double, List<Vec3>?>()
        val arcPoints = { u: Double -> cache.getOrPut(u) { pipeArcPoints(u, grid) } }
        val lowPts = arcPoints(lo) ?: return null
        if (railChecks.any { arcPoints(lo + grid.span * it) == null }) return null
        val h = grid.span * sqrt(tolerance.linear / max(grid.span * speedMid, 1.0)).coerceIn(stepMin, stepMax)
        var broken = false
        val evalRail = { u: Double, j: Int ->
            arcPoints(u)?.get(j) ?: run {
                broken = true
                lowPts[j]
            }
        }
        val derivRail = { u: Double, j: Int ->
            val a = max(lo, u - h)
            val b = min(hi, u + h)
            (evalRail(b, j) - evalRail(a, j)) / (b - a)
        }
        val railSpecs = (0 until grid.vCount).map { j ->
            ({ u: Double -> evalRail(u, j) }) to ({ u: Double -> derivRail(u, j) })
        }
        val rails = hermitesThrough(railSpecs, lo, hi, tolerance.linear * half)
        return rails.takeUnless { broken }
    }

    private fun assemblePipeWedge(
        lo: Double,
        hi: Double,
        cuts: Triple<Cut, Cut, Cut>,
        vKnots: List<Double>,
        rails: List<BSplineCurve>,
    ): Body? {
        val (low, high, middle) = cuts
        val midU = (lo + hi) * half
        val net = rails.first().points.indices.map { i -> rails.map { it.points[i] } }
        val finiteNet = net.all { row -> row.all { p -> p.x.isFinite() && p.y.isFinite() && p.z.isFinite() } }
        if (!finiteNet) return null
        val blendSurf = BSplineSurface(three, three, rails.first().knots, vKnots, net)
        val onFirst = Edge(rails.first(), lo, hi, low.onFirst, high.onFirst)
        val onSecond = Edge(rails.last(), lo, hi, low.onSecond, high.onSecond)
        val lowArc = Edge(BSplineCurve(three, vKnots, net.first()), 0.0, 1.0, low.onFirst, low.onSecond)
        val highArc = Edge(BSplineCurve(three, vKnots, net.last()), 0.0, 1.0, high.onFirst, high.onSecond)
        val apex = along(meetingThrough(lo, hi, low.apex.position, high.apex.position), low.apex, high.apex, middle.apex.position)
        val blendForward = (blendSurf.normal(Vec2(midU, half)) dot (middle.centre - blendSurf.point(Vec2(midU, half)))) > 0.0
        val across = { one: Edge, other: Edge -> other.curve.point(other.parameterOf(one.midpoint)) - one.midpoint }
        val blendEdges = listOf(onFirst, highArc, onSecond, lowArc)
        val blendLoop = orientedLoop(blendEdges, blendSurf, blendForward, onFirst, across(onFirst, onSecond))
        val orientOpposite = { edges: List<Edge>, shared: Edge ->
            val loop = Loop(walk(edges.first().startVertex, edges))
            val sharedForward = blendLoop.coedges.first { it.edge === shared }.forward
            if (loop.coedges.first { it.edge === shared }.forward != sharedForward) loop else loop.reversed()
        }
        val side = { face: Face, contact: Edge, lowSide: Edge, highSide: Edge, tag: String ->
            val sideLoop = orientOpposite(listOf(apex, highSide, contact, lowSide), contact)
            Face(face.surface, sideForward(face), listOf(sideLoop), FaceName("$name.$tag"))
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
                Face(blendSurf, blendForward, listOf(blendLoop), blendName),
                side(ball.first, onFirst, low.sideFirstTilted, high.sideFirstTilted, "first"),
                side(ball.second, onSecond, low.sideSecondTilted, high.sideSecondTilted, "second"),
                lowCap,
                highCap,
            ),
        )
        val nonDegenerate = built.edges.all { e ->
            val d0 = e.curve.derivative(e.start).length
            val d1 = e.curve.derivative(e.end).length
            d0 > tolerance.linear && d1 > tolerance.linear && d0.isFinite() && d1.isFinite()
        }
        return built.takeIf { nonDegenerate && BodyCheck.findings(it, tolerance).isEmpty() }
    }
}

private fun settleApex(
    seed: Vec3,
    surfaces: Pair<Surface, Surface>,
    plane: Pair<Vec3, Vec3>,
    tolerance: Tolerance,
    settled: Double,
): Pair<Vec3, Double> {
    val (s1, s2) = surfaces
    val (centre, along) = plane
    var p = seed
    var g1 = s1.signedDistance(p)
    var g2 = s2.signedDistance(p)
    var g3 = (p - centre) dot along
    var cur = maxOf(abs(g1), abs(g2), abs(g3))
    var stepCount = 0
    while (cur > settled && stepCount++ < Double.SIZE_BITS - 1) {
        stillWanted()
        val n1 = s1.normal(s1.parameters(p))
        val n2 = s2.normal(s2.parameters(p))
        val n2x3 = n2 cross along
        val det = n1 dot n2x3
        if (abs(det) <= tolerance.angular) break
        val next = p - (n2x3 * g1 + (along cross n1) * g2 + (n1 cross n2) * g3) / det
        val ng1 = s1.signedDistance(next)
        val ng2 = s2.signedDistance(next)
        val ng3 = (next - centre) dot along
        val nextErr = maxOf(abs(ng1), abs(ng2), abs(ng3))
        if (nextErr >= cur - settled) break
        p = next
        g1 = ng1
        g2 = ng2
        g3 = ng3
        cur = nextErr
    }
    return p to max(abs(g1), abs(g2))
}

private fun bestCurveThrough(curves: List<Curve>, from: Vec3, to: Vec3, limit: Double): Curve? {
    var best: Curve? = null
    var bestMiss = Double.POSITIVE_INFINITY
    for (curve in curves) {
        val miss = curve.point(curve.parameter(from)).distanceTo(from) + curve.point(curve.parameter(to)).distanceTo(to)
        if (miss < bestMiss) {
            bestMiss = miss
            best = curve
        }
    }
    return best?.takeIf { bestMiss <= limit }
}
