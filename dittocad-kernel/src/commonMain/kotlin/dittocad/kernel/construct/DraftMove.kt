package dittocad.kernel.construct

import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesCalledAll
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.parameterPolyline
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The faces [drafted] set at [angle] to the pull, the normal of the neutral plane [neutral], for pulling the body from a
 * mould along it. Each takes the surface of that one slope through its neutral curve, where its own surface crosses the
 * neutral plane, its outward normal leaning [angle] towards the pull so the body narrows along it, a hole widening:
 * through a straight neutral curve that surface is a plane, through a circle about the pull a cone. So a flat face
 * turns about its line in the neutral plane, whatever angle it stood at; a cylinder lying along the neutral plane goes
 * flat; and a cylinder, cone or torus about the pull, and any ball, becomes a cone. Every other face keeps its surface.
 */
internal class DraftMove(
    private val drafted: Set<FaceName>,
    private val angle: Double,
    private val neutral: Frame,
    private val tolerance: Tolerance,
) : SurfaceMove {
    private val pull = neutral.z

    // Each drafted face's surface of one slope, and whether the face holds the body on that surface's own side.
    private val sloped = LinkedHashMap<FaceName, Pair<Surface, Boolean>>()

    // A tilt moves a face along its normal by nothing at the neutral plane: corners start where they were.
    override fun distanceOf(face: Face): Double = 0.0

    // A face set at a new angle may close a face up, part a four-face corner, or merge a closing edge.
    override val closing: Boolean get() = true
    override val flips: Boolean get() = true
    override val merges: Boolean get() = true

    override fun surfaceOf(face: Face): Surface = if (face.name in drafted) slopeOf(face).first else face.surface

    override fun forwardOf(face: Face): Boolean = if (face.name in drafted) slopeOf(face).second else face.forward

    private fun slopeOf(face: Face): Pair<Surface, Boolean> = sloped.getOrPut(face.name) {
        val within = face.interiorPoints().firstOrNull() ?: face.bounds.center
        when (val surface = face.surface) {
            is Plane -> tilted(face, surface, within) to face.forward
            is Cylinder -> when {
                (surface.frame.z cross pull).length <= tolerance.angular -> coned(face, surface.frame.origin, within, surface.frame.x) {
                    surface.radius
                }
                abs(surface.frame.z dot pull) <= tolerance.angular -> flattened(face, surface, within) to true
                else -> ruledDraft(face, within) ?: notBuilt(face, "drafting a cylinder leaning to the pull is not built yet")
            }
            is Cone -> if ((surface.frame.z cross pull).length > tolerance.angular) {
                ruledDraft(face, within) ?: notBuilt(face, "drafting a cone leaning to the pull is not built yet")
            } else {
                coned(face, surface.frame.origin, within, surface.frame.x) { height ->
                    abs(surface.radius + surface.slope * height * (surface.frame.z dot pull))
                }
            }
            is Sphere -> coned(face, surface.frame.origin, within, pull.anyPerpendicular()) { height ->
                sqrt((surface.radius * surface.radius - height * height).coerceAtLeast(0.0))
            }
            is Torus -> if ((surface.frame.z cross pull).length > tolerance.angular) {
                ruledDraft(face, within) ?: notBuilt(face, "drafting a torus leaning to the pull is not built yet")
            } else {
                val reach = (within - surface.frame.origin).let { (it - pull * (it dot pull)).length }
                coned(face, surface.frame.origin, within, surface.frame.x) { height ->
                    val half = sqrt((surface.minor * surface.minor - height * height).coerceAtLeast(0.0))
                    if (reach >= surface.major) surface.major + half else surface.major - half
                }
            }
            else -> ruledDraft(face, within) ?: notBuilt(face, "drafting a ${surface::class.simpleName} face is not built yet")
        }
    }

    /** The curve a face is drafted about, from [sFrom] to [sTo], and where between them it passes [corners] of the face. */
    private data class NeutralCurve(
        val curve: Curve,
        val sFrom: Double,
        val sTo: Double,
        val closed: Boolean,
        val corners: List<Double> = emptyList(),
    )

    /**
     * Exact developable ruled constant-draft surface through the neutral curve where [face] crosses [neutral]:
     * analytic [Plane] for a straight neutral line, analytic [Cone] for a circular neutral curve in [neutral], and
     * ruled [BSplineSurface] S(s, h) = N(s) + h * (pull - tan(angle) * u(s)) otherwise.
     */
    private fun ruledDraft(face: Face, within: Vec3): Pair<Surface, Boolean>? {
        val nc = neutralCurveOf(face, within) ?: return null
        val span = nc.sTo - nc.sFrom
        val sMid = (nc.sFrom + nc.sTo) * HALF
        val uMid = neutralOutwardDir(face, nc.curve, sMid, within) ?: return null
        analyticNeutralDraft(nc.curve, sMid, uMid)?.let { return it }
        return buildRuledBspline(face, nc, span, sMid, uMid)
    }

    /**
     * The surface [face], a cone or a cylinder leaning to the pull, is drafted to, carried on over the whole of [about]
     * along the curve the face's own surface crosses the neutral plane in; null for another face, or one whose curve closes.
     */
    fun carriedOn(face: Face, about: Aabb): Pair<Surface, Boolean>? = carriedRim(face, about)?.on(this)

    // The section and the interval covered by the body stay fixed throughout a draft.
    private fun carriedRim(face: Face, about: Aabb): Rim? {
        val axis = (face.surface as? Cone)?.frame?.z ?: (face.surface as? Cylinder)?.frame?.z ?: return null
        val within = face.interiorPoints().firstOrNull() ?: return null
        if ((axis cross pull).length <= tolerance.angular) return null
        val meeting = intersect(face.surface, Plane(neutral), tolerance, about) as? SurfaceIntersection.Curves ?: return null
        val own = nearestEdgeMidpoint(face)
        val curve = meeting.curves.minByOrNull { c -> distanceToCurve(own, c) }?.takeIf { it.period == null } ?: return null
        val middle = curve.parameter(own - pull * above(own))
        // Past its turn the curve comes back along the other side of the cone, where the face does not lie.
        val ends = (about.corners.map { curve.parameter(it - pull * above(it)) } + middle)
            .filter { (curve.derivative(it) dot curve.derivative(middle)) > 0.0 }
        val out = neutralOutwardDir(face, curve, middle, within) ?: return null
        val nc = NeutralCurve(curve, ends.min(), ends.max(), closed = false)
        val reach = about.size.length
        return Rim { it.buildRuledBspline(face, nc, nc.sTo - nc.sFrom, middle, out, reach) }
    }

    fun carriedLike(from: Body, face: Face, made: Body, placed: Face): Rim? {
        val rim = carriedRim(face, from.bounds.grown(face.bounds.size.length)) ?: return null
        val target = placed.surface to placed.forward
        if (rim.on(this) != target) return null
        return Rim(DraftTrim(from, made, placed, tolerance)) { move ->
            if (move.angle == angle) target else rim.on(DraftMove(drafted, move.angle, neutral, tolerance))
        }
    }

    /**
     * The surface [face], a cylinder or a cone leaning to the pull, is drafted to, carried round the ellipse its own surface
     * crosses the neutral plane in until it is past [about]; null for another face, or where [about] holds the whole ellipse.
     */
    fun carriedRound(face: Face, about: Aabb): BSplineSurface? {
        val ellipse = ellipseOf(face, about) ?: return null
        val at = face.edges.minBy { abs(above(it.midpoint)) }.midpoint
        val centre = if (((at - ellipse.frame.origin) dot ellipse.frame.x) >= 0.0) 0.0 else PI
        val way = ellipse.frame.x * cos(centre)
        val past = about.corners.maxOf { -(level(it - ellipse.frame.origin) dot way) } / ellipse.major
        val out = face.interiorPoints().firstOrNull()?.let { neutralOutwardDir(face, ellipse, centre, it) }
        if (past >= 1.0 || out == null) return null
        // Its ends stand midway between where the body ends and where the ellipse would come round to meet itself.
        val turn = (acos(-past.coerceAtLeast(-1.0)) + PI) * HALF
        val round = NeutralCurve(ellipse, centre - turn, centre + turn, closed = true)
        return buildRuledBspline(face, round, turn + turn, centre, out, about.size.length)?.first as? BSplineSurface
    }

    /** The ellipse the neutral plane cuts the cylinder or cone of [face] in, nearest it; null where it cuts neither so. */
    private fun ellipseOf(face: Face, about: Aabb): Ellipse? {
        if (face.surface !is Cylinder && face.surface !is Cone) return null
        val meeting = intersect(face.surface, Plane(neutral), tolerance, about.grown(about.size.length)) as? SurfaceIntersection.Curves
        val at = nearestEdgeMidpoint(face)
        return meeting?.curves?.filterIsInstance<Ellipse>()?.minByOrNull { distanceToCurve(at, it) }
    }

    private fun nearestEdgeMidpoint(face: Face): Vec3 = face.edges.minBy { abs(above(it.midpoint)) }.midpoint

    private fun distanceToCurve(at: Vec3, curve: Curve): Double = curve.point(curve.parameter(at)).distanceTo(at)

    private fun onNeutral(edge: Edge): Boolean = abs(above(edge.startVertex.position)) <= tolerance.linear &&
        abs(above(edge.midpoint)) <= tolerance.linear &&
        abs(above(edge.endVertex.position)) <= tolerance.linear

    private fun rim(edge: Edge) = NeutralCurve(edge.curve, min(edge.start, edge.end), max(edge.start, edge.end), edge.isClosed)

    // The first edge on the neutral plane fixes the draft only where neutralCurveOf takes that edge alone.
    fun analyticRim(face: Face): Rim? {
        val edge = face.edges.firstOrNull(::onNeutral) ?: return null
        if (edge.curve !is Line && edge.curve !is Circle) return null
        val nc = rim(edge)
        if (nc.sTo - nc.sFrom <= tolerance.linear) return null
        val middle = (nc.sFrom + nc.sTo) * HALF
        val within = face.interiorPoints().firstOrNull() ?: face.bounds.center
        val out = neutralOutwardDir(face, nc.curve, middle, within) ?: return null
        return Rim { it.analyticNeutralDraft(nc.curve, middle, out) }
    }

    class Rim(val trim: DraftTrim? = null, private val follow: (DraftMove) -> Pair<Surface, Boolean>?) {
        fun on(move: DraftMove) = follow(move)
    }

    private fun neutralCurveOf(face: Face, within: Vec3): NeutralCurve? {
        val along = face.edges.filter(::onNeutral)
        // A cut into the face can part its neutral edge: the pieces lie on the one curve, and the face drafts about all of it.
        // One piece of a line or a circle gives the whole of it.
        val fitted = along.size > 1 && along.none { it.curve is Line || it.curve is Circle }
        val parted = if (fitted) intersectNeutralCurve(face, within, along)?.let { throughCorners(it, along) } else null
        val nc = parted
            ?: along.firstOrNull()?.let { edge ->
                rim(edge).takeUnless { edge.curve !is Line && edge.curve !is Circle && reachesPast(face, it) }
            }
            ?: beyondBorder(face)
            ?: intersectNeutralCurve(face, within, face.edges)
        return nc?.takeIf { it.sTo - it.sFrom > tolerance.linear }
    }

    private fun beyondBorder(face: Face): NeutralCurve? {
        val spline = face.surface as? BSplineSurface ?: return null
        return when (val section = spline.draftSection(neutral, tolerance)) {
            is Circle -> NeutralCurve(section, -PI, PI, closed = true)
            is Line -> NeutralCurve(section, 0.0, face.bounds.size.length, closed = false)
            is BSplineCurve -> {
                val closed = section.point(section.from).distanceTo(section.point(section.to)) <= tolerance.linear
                NeutralCurve(section, section.from, section.to, closed)
            }
            else -> null
        }
    }

    /** Whether [face] reaches past the ends of [nc] by more than the drafted surface is run on there. */
    private fun reachesPast(face: Face, nc: NeutralCurve): Boolean {
        if (nc.closed) return false
        val past = (nc.sTo - nc.sFrom) * HALF
        return reachesPastEnd(face, nc.curve, nc.sFrom, -1.0, past) || reachesPastEnd(face, nc.curve, nc.sTo, 1.0, past)
    }

    private fun reachesPastEnd(face: Face, curve: Curve, s: Double, way: Double, past: Double): Boolean {
        val end = curve.point(s)
        val out = curve.derivative(s) * way
        val levelOut = level(out)
        val limit = past * (out dot out)
        return face.edges.any { edge ->
            (level(edge.startVertex.position - end) dot levelOut) > limit ||
                (level(edge.midpoint - end) dot levelOut) > limit ||
                (level(edge.endVertex.position - end) dot levelOut) > limit
        }
    }

    /** The curve [face]'s surface crosses the neutral plane in, as far as [edges] of the face reach along it. */
    private fun intersectNeutralCurve(face: Face, within: Vec3, edges: List<Edge>): NeutralCurve? {
        val meeting = intersect(face.surface, Plane(neutral), tolerance, face.bounds.grown(face.bounds.size.length))
            as? SurfaceIntersection.Curves ?: return null
        val projected = within - pull * above(within)
        val curve = meeting.curves.minByOrNull { c -> c.point(c.parameter(projected)).distanceTo(projected) } ?: return null
        // A whole conic rim turns round the axis even when its projection misses the centre of a distant section.
        val turned = curve is Ellipse && (face.surface is Cylinder || face.surface is Cone)
        val whole = turned && face.edges.any { it.isClosed && (it.curve is Circle || it.curve is Ellipse) }
        if (whole) return NeutralCurve(curve, 0.0, 2 * PI, closed = true)
        val period = curve.period
        val reach = if (period != null) {
            spanned(face, curve, period)
        } else {
            val ps = edges.flatMap { listOf(it.startVertex.position, it.midpoint, it.endVertex.position) }
                .map { p -> curve.parameter(p - pull * above(p)) }
            ps.min() to ps.max()
        }
        return reach?.let { (from, to) -> NeutralCurve(curve, from, to, closed = false) }
            ?: period?.let { NeutralCurve(curve, 0.0, it, closed = true) }
    }

    /** The stretch of [curve], closed in [period], that [face] stands over; null where it goes all the way round. */
    private fun spanned(face: Face, curve: Curve, period: Double): Pair<Double, Double>? {
        val half = period * HALF
        val rounds = face.loops.map { loop ->
            val drawn = loop.parameterPolyline(face.surface, face.forward).map(face.surface::point)
            (drawn + drawn.first()).map { curve.parameter(it - pull * above(it)) }
                .runningReduce { last, s -> wrapped(s, last - half, period) }
        }
        val widest = rounds.maxBy { it.max() - it.min() }
        return (widest.min() to widest.max()).takeIf { (from, to) ->
            to - from < period && rounds.all { abs(it.last() - it.first()) < half }
        }
    }

    /** [nc] led through the ends of [edges], which the file writes a little off it, as the drafted face meets the others there; round a closed one it is kept. */
    private fun throughCorners(nc: NeutralCurve, edges: List<Edge>): NeutralCurve? {
        if (nc.closed) return nc
        val ends = edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().map { it.position }
        val turned = { s: Double -> nc.curve.period?.let { wrapped(s, (nc.sFrom + nc.sTo - it) * HALF, it) } ?: s }
        val passed = ends.map { turned(nc.curve.parameter(it)) to it }.sortedBy { it.first }
        if (passed.zipWithNext().any { (a, b) -> b.first - a.first <= tolerance.linear }) return null
        val offs = passed.map { (s, at) -> at - nc.curve.point(s) }
        fun stretch(s: Double) = passed.indexOfLast { it.first <= s }.coerceIn(0, passed.size - 2)
        fun turn(i: Int) = (offs[i + 1] - offs[i]) / (passed[i + 1].first - passed[i].first)
        val point = { s: Double -> stretch(s).let { i -> nc.curve.point(s) + offs[i] + turn(i) * (s - passed[i].first) } }
        val derivative = { s: Double -> nc.curve.derivative(s) + turn(stretch(s)) }
        val corners = passed.drop(1).dropLast(1).map { it.first }
        val (from, to) = passed.first().first to passed.last().first
        val led = hermitesThrough(listOf(point to derivative), from, to, tolerance.linear * HALF, corners).single()
        return NeutralCurve(led, from, to, closed = false, corners)
    }

    private fun neutralOutwardDir(face: Face, curve: Curve, sMid: Double, within: Vec3): Vec3? {
        val tMid = curve.derivative(sMid)
        val rawUMid = if (tMid.length > tolerance.linear) (tMid.normalized() cross pull) else Vec3.ZERO
        val refOut = level(face.normalAt(curve.point(sMid))).takeIf { it.length > tolerance.angular }
            ?: level(face.normalAt(within)).takeIf { it.length > tolerance.angular }
        return if (rawUMid.length > tolerance.angular && refOut != null) {
            val unit = rawUMid.normalized()
            if ((unit dot refOut) >= 0.0) unit else -unit
        } else {
            null
        }
    }

    private fun analyticNeutralDraft(c: Curve, sMid: Double, uMid: Vec3): Pair<Surface, Boolean>? = when (c) {
        is Line -> Plane(Frame.fromZ(c.point(sMid), leaned(uMid), c.direction)) to true
        is Circle -> if ((c.frame.z cross pull).length <= tolerance.angular) {
            val rad = level(c.point(sMid) - c.frame.origin)
            if (rad.length > tolerance.linear) {
                val outside = (uMid dot rad.normalized()) > 0.0
                Cone(Frame.fromZ(c.frame.origin, pull, c.frame.x), c.radius, if (outside) -tan(angle) else tan(angle)) to outside
            } else {
                null
            }
        } else {
            null
        }
        else -> null
    }

    private fun buildRuledBspline(
        face: Face,
        nc: NeutralCurve,
        span: Double,
        sMid: Double,
        uMid: Vec3,
        reach: Double = face.bounds.size.length,
    ): Pair<Surface, Boolean>? {
        val (pointAt, derivAt) = ruledEvaluators(nc, span, sMid, uMid)
        val hs = faceEdgeHeights(face)
        val checkS = listOf(nc.sFrom, (nc.sFrom + sMid) * HALF, sMid, (sMid + nc.sTo) * HALF, nc.sTo)
        val (h0, h1) = safeHeightRange(hs, reach, checkS, nc.curve, derivAt) ?: return null
        val sPad = if (nc.closed) 0.0 else span * HALF
        val low = nc.sFrom - sPad
        val high = nc.sTo + sPad
        val breaks = if (nc.closed) emptyList() else (listOf(nc.sFrom) + nc.corners + nc.sTo).filter { it > low && it < high }
        val (c0, c1) = hermitesThrough(
            listOf(
                { s: Double -> pointAt(s, h0) } to { s: Double -> derivAt(s, h0) },
                { s: Double -> pointAt(s, h1) } to { s: Double -> derivAt(s, h1) },
            ),
            low,
            high,
            // A curve led through corners is a fit itself, and the two together stray no further than the tolerance.
            if (nc.corners.isEmpty()) tolerance.linear else tolerance.linear * HALF,
            breaks,
        )
        val net = c0.points.zip(c1.points) { a, b -> listOf(a, b) }
        val degreeU = 3
        val surface = BSplineSurface(degreeU, 1, c0.knots, listOf(0.0, 0.0, 1.0, 1.0), net)
        val vMid = (((hs.min() + hs.max()) * HALF) - h0) / (h1 - h0)
        val forward = (surface.normal(Vec2(sMid, vMid.coerceIn(0.0, 1.0))) dot leaned(uMid)) > 0.0
        return surface to forward
    }

    private fun ruledEvaluators(
        nc: NeutralCurve,
        span: Double,
        sMid: Double,
        uMid: Vec3,
    ): Pair<(Double, Double) -> Vec3, (Double, Double) -> Vec3> {
        val rawUMid = (nc.curve.derivative(sMid).normalized() cross pull).normalized()
        val sign = if ((rawUMid dot uMid) >= 0.0) 1.0 else -1.0
        val slope = tan(angle)
        fun rAt(s: Double): Vec3 {
            val t = nc.curve.derivative(s)
            val flat = t - pull * (t dot pull)
            return pull - ((flat.normalized() cross pull) * sign).normalized() * slope
        }
        val minStep = 1e-6
        val maxStep = 1e-3
        val step = span * sqrt(tolerance.linear / max(span, 1.0)).coerceIn(minStep, maxStep)
        // Share curve point and ruling direction evaluations between the h0 and h1 boundary rails.
        val bases = LinkedHashMap<Double, Pair<Vec3, Vec3>>()
        fun over(s: Double, h: Double): Vec3 {
            val (p, r) = bases.getOrPut(s) { nc.curve.point(s) to rAt(s) }
            return p + r * h
        }
        fun along(s: Double, h: Double): Vec3 {
            val a = if (nc.closed) s - step else max(nc.sFrom, s - step)
            val b = if (nc.closed) s + step else min(nc.sTo, s + step)
            return (over(b, h) - over(a, h)) / (b - a)
        }

        // Run straight on at the speed each height reaches the end with: at any other the fit would bend sharply there.
        fun within(s: Double) = if (nc.closed) s else s.coerceIn(nc.sFrom, nc.sTo)
        fun pointAt(s: Double, h: Double): Vec3 = within(s).let { at -> if (at == s) over(s, h) else over(at, h) + along(at, h) * (s - at) }
        fun derivAt(s: Double, h: Double): Vec3 = along(within(s), h)
        return ::pointAt to ::derivAt
    }

    private fun faceEdgeHeights(face: Face): List<Double> {
        val curvedSteps = 8
        return face.edges.flatMap { e ->
            if (e.curve is Line) {
                listOf(e.startVertex.position, e.midpoint)
            } else {
                (0 until curvedSteps).map { i -> e.curve.point(e.start + (e.end - e.start) * i / curvedSteps.toDouble()) }
            }
        }.map(::above)
    }

    private fun safeHeightRange(
        hs: List<Double>,
        faceSize: Double,
        checkS: List<Double>,
        curve: Curve,
        derivAt: (Double, Double) -> Vec3,
    ): Pair<Double, Double>? {
        val hLo = min(hs.min(), 0.0)
        val hHi = max(hs.max(), 0.0)
        val hSpan = max(hs.max() - hs.min(), faceSize)
        val unitTangents = checkS.mapNotNull { s ->
            val t = curve.derivative(s)
            if (t.length <= tolerance.linear) null else s to t.normalized()
        }
        if (unitTangents.size != checkS.size) return null
        fun validAt(h: Double): Boolean = unitTangents.all { (s, tUnit) -> (derivAt(s, h) dot tUnit) > tolerance.linear }
        fun maxSafePad(base: Double, dir: Double): Double? {
            if (!validAt(base)) return null
            if (validAt(base + dir * hSpan)) return hSpan
            var lo = 0.0
            var hi = hSpan
            val stop = max(tolerance.linear, hSpan * tolerance.angular)
            while (hi - lo > stop) {
                val mid = (lo + hi) * HALF
                if (validAt(base + dir * mid)) lo = mid else hi = mid
            }
            val margin = 0.9
            return lo * margin
        }
        val padLo = maxSafePad(hLo, -1.0)
        val padHi = maxSafePad(hHi, 1.0)
        return if (padLo != null && padHi != null && (hHi + padHi) - (hLo - padLo) > tolerance.linear) {
            (hLo - padLo) to (hHi + padHi)
        } else {
            null
        }
    }

    private fun notBuilt(face: Face, said: String): Nothing = fail(FailureKind.UNSUPPORTED_GEOMETRY, said, faces = listOf(face.name))

    /** How far [p] stands above the neutral plane along the pull. */
    private fun above(p: Vec3): Double = (p - neutral.origin) dot pull

    /** [v] without its part along the pull. */
    private fun level(v: Vec3): Vec3 = v - pull * (v dot pull)

    /** The outward normal of a drafted surface whose level outward direction is [out]: leaning [angle] towards the pull. */
    private fun leaned(out: Vec3): Vec3 = out * cos(angle) + pull * sin(angle)

    /** [plane] turned about its line in the neutral plane to stand at [angle] to the pull. */
    private fun tilted(face: Face, plane: Plane, within: Vec3): Plane {
        val outward = if (face.forward) plane.frame.z else -plane.frame.z
        val out = level(outward)
        if (out.length <= tolerance.angular) {
            fail(
                FailureKind.INVALID_INPUT,
                NO_PIVOT_LINE,
                faces = listOf(face.name),
                remedy = "draft faces that cross the neutral plane, or stand over it",
            )
        }
        // Down the face's own steepest line the height falls by that line's squared length for each of it gone.
        val steepest = pull - outward * (outward dot pull)
        val pivot = within - steepest * (above(within) / (steepest dot steepest))
        val normal = leaned(out.normalized())
        return Plane(Frame.fromZ(pivot, if (face.forward) normal else -normal, plane.frame.x))
    }

    /** [cylinder], lying along the neutral plane, as the plane at [angle] to the pull through the line it crosses that plane on nearest [within]. */
    private fun flattened(face: Face, cylinder: Cylinder, within: Vec3): Plane {
        val axis = cylinder.frame.z
        val across = (pull cross axis).normalized()
        val depth = above(cylinder.frame.origin)
        // A plane the cylinder touches along a line, as a fillet runs into the face beside it, crosses it on that line alone.
        val half = (cylinder.radius * cylinder.radius - depth * depth).let {
            if (abs(cylinder.radius - abs(depth)) <=
                tolerance.linear
            ) {
                0.0
            } else {
                it
            }
        }
        val side = (face.normalAt(within) dot across).let { if (face.forward) it else -it }
        if (half < 0.0 || abs(side) <= tolerance.angular) {
            fail(
                FailureKind.INVALID_INPUT,
                NO_PIVOT_ON_ROUND,
                faces = listOf(face.name),
                remedy = "draft round faces that cross the neutral plane",
            )
        }
        val way = if (side > 0.0) 1.0 else -1.0
        val line = cylinder.frame.origin - pull * depth + across * (way * sqrt(half))
        val out = across * (way * if (face.forward) 1.0 else -1.0)
        return Plane(Frame.fromZ(line, leaned(out), axis))
    }

    /**
     * The cone about the pull through [centre] at [angle] to it, through the circle the face's surface crosses the
     * neutral plane on, of the radius [across] gives for the neutral plane's height above [centre]: narrowing along the
     * pull where the face looks away from the axis at [within], and a hole's, widening, where it looks towards it.
     */
    private fun coned(face: Face, centre: Vec3, within: Vec3, x: Vec3, across: (Double) -> Double): Pair<Cone, Boolean> {
        val radius = across(-above(centre))
        val away = face.normalAt(within) dot level(within - centre)
        if (radius <= tolerance.linear || abs(away) <= tolerance.linear * tolerance.angular) {
            fail(
                FailureKind.INVALID_INPUT,
                NO_PIVOT_CIRCLE,
                faces = listOf(face.name),
                remedy = "draft round faces that cross the neutral plane",
            )
        }
        val outside = away > 0.0
        return Cone(Frame.fromZ(centre - pull * above(centre), pull, x), radius, if (outside) -tan(angle) else tan(angle)) to outside
    }

    /**
     * A smooth edge between faces a draft leaves as they were stays as it was; between a drafted face and another that
     * still meet smoothly along a straight edge, as a flat side meets a rounded corner drafted with it, it runs straight
     * between its moved corners. Where the two meet smoothly no more they cross, and meet anew.
     */
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve? {
        if (a.name !in drafted && b.name !in drafted) return edge.curve
        if (edge.curve !is Line || start.distanceTo(end) <= tolerance.linear) return null
        val line = Line(start, (end - start).normalized())
        val (first, second) = surfaceOf(a) to surfaceOf(b)
        val middle = (start + end) * HALF
        val way = if (forwardOf(a) == forwardOf(b)) 1.0 else -1.0
        return line.takeIf {
            abs(first.signedDistance(middle)) <= tolerance.linear && abs(second.signedDistance(middle)) <= tolerance.linear &&
                (first.gradient(middle) - second.gradient(middle) * way).length <= SMOOTH_NORMALS
        }
    }

    private companion object {
        const val HALF = 0.5
    }
}

internal const val NO_PIVOT_LINE = "a face that lies along the neutral plane crosses it nowhere, so has no line to turn about"

internal const val NO_PIVOT_ON_ROUND = "a round face that lies along the neutral plane and does not cross it has no line to turn about"

internal const val NO_PIVOT_CIRCLE = "a round face that crosses the neutral plane in no circle has none to turn about"

internal fun Failure.isMissingNeutralPivot(): Boolean =
    kind == FailureKind.INVALID_INPUT && (message == NO_PIVOT_LINE || message == NO_PIVOT_ON_ROUND || message == NO_PIVOT_CIRCLE)

internal object DraftCarriedWork {
    @Volatile
    var facesChecked = 0L
        internal set

    @Volatile
    var gradientsEvaluated = 0L
        internal set

    internal fun checked() {
        facesChecked++
    }

    internal fun gradient() {
        gradientsEvaluated++
    }
}

/**
 * The cylinders about [pull] of this body, not among [drafted], whose straight edges along the pull all lie between
 * them and drafted faces they meet smoothly, at least one: rounds a draft of the faces round them carries, as a box's rounded uprights
 * between its drafted sides. A round the draft carries may in turn carry the next.
 */
internal fun Body.roundsCarried(drafted: Set<FaceName>, pull: Vec3, tolerance: Tolerance): Set<FaceName> {
    val carried = LinkedHashSet<FaceName>()
    val isAlong = { edge: Edge -> ((edge.curve as? Line)?.direction?.cross(pull)?.length ?: 1.0) <= tolerance.angular }
    var frontier: List<Face> = facesCalledAll(drafted)
    while (frontier.isNotEmpty()) {
        val candidates = frontier.flatMapTo(LinkedHashSet()) { seed ->
            seed.edges.filter(isAlong).flatMap(this::facesOn)
        }
        val more = candidates.filter { face ->
            if (face.name in drafted || face.name in carried) return@filter false
            DraftCarriedWork.checked()
            val cylinder = face.surface as? Cylinder ?: return@filter false
            if ((cylinder.frame.z cross pull).length > tolerance.angular) return@filter false
            val along = face.edges.filter(isAlong)
            along.isNotEmpty() && along.all { edge -> edgeCarriedSmoothly(face, edge, drafted, carried, tolerance) }
        }
        carried += more.map { it.name }
        frontier = more.flatMap { facesCalled(it.name) }
    }
    return carried
}

private fun Body.edgeCarriedSmoothly(
    round: Face,
    edge: Edge,
    drafted: Set<FaceName>,
    carried: Set<FaceName>,
    tolerance: Tolerance,
): Boolean {
    val others = facesOn(edge).filter { it !== round }
    if (others.isEmpty() || others.any { it.name !in drafted && it.name !in carried }) return false
    val mid = edge.midpoint
    DraftCarriedWork.gradient()
    val a = round.surface.gradient(mid).normalized()
    return others.all { other ->
        DraftCarriedWork.gradient()
        (a cross other.surface.gradient(mid).normalized()).length <= tolerance.angular
    }
}

/** The cylinders about [pull] of this body that [face] runs into smoothly along a straight edge. */
internal fun Body.roundsBeside(face: FaceName, pull: Vec3, tolerance: Tolerance): Set<FaceName> {
    val found = LinkedHashSet<FaceName>()
    for (drafted in facesCalled(face)) {
        for (edge in drafted.edges) {
            if (edge.curve is Line) addRoundsBesideEdge(drafted, edge, pull, tolerance, found)
        }
    }
    return found
}

private fun Body.addRoundsBesideEdge(drafted: Face, edge: Edge, pull: Vec3, tolerance: Tolerance, found: MutableSet<FaceName>) {
    val axialRounds = facesOn(edge).filter { round ->
        val cylinder = round.surface as? Cylinder
        round !== drafted && cylinder != null && (cylinder.frame.z cross pull).length <= tolerance.angular
    }
    if (axialRounds.isEmpty()) return
    val mid = edge.midpoint
    DraftCarriedWork.gradient()
    val b = drafted.surface.gradient(mid).normalized()
    for (round in axialRounds) {
        DraftCarriedWork.gradient()
        if ((round.surface.gradient(mid).normalized() cross b).length <= tolerance.angular) found.add(round.name)
    }
}
