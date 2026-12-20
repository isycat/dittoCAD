package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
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
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.interiorPoints
import kotlin.math.abs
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

    /**
     * Exact developable ruled constant-draft [BSplineSurface] through the neutral curve where [face] crosses [neutral]:
     * S(s, h) = N(s) + h * (pull - tan(angle) * u(s)), where u(s) is the unit horizontal outward normal to N(s).
     */
    private fun ruledDraft(face: Face, within: Vec3): Pair<Surface, Boolean>? =
        RuledDraftSurface(neutral, angle, tolerance).build(face, within)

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
                "a face that lies along the neutral plane crosses it nowhere, so has no line to turn about",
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
                "a round face that lies along the neutral plane and does not cross it has no line to turn about",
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
                "a round face that crosses the neutral plane in no circle has none to turn about",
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

/**
 * The cylinders about [pull] of this body, not among [drafted], whose straight edges along the pull all lie between
 * them and drafted faces they meet smoothly, at least one: rounds a draft of the faces round them carries, as a box's rounded uprights
 * between its drafted sides. A round the draft carries may in turn carry the next.
 */
internal fun Body.roundsCarried(drafted: Set<FaceName>, pull: Vec3, tolerance: Tolerance): Set<FaceName> {
    val users = faces.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
    val carried = LinkedHashSet<FaceName>()
    // A drafted face, or a round already carried, meeting the round smoothly along [edge].
    val carries = { other: Face, round: Face, edge: Edge ->
        val (a, b) = round.surface.gradient(edge.midpoint).normalized() to other.surface.gradient(edge.midpoint).normalized()
        (other.name in drafted || other.name in carried) && (a cross b).length <= tolerance.angular
    }
    do {
        val more = faces.filter { face ->
            val cylinder = face.surface as? Cylinder
            val along = face.edges.filter { edge -> ((edge.curve as? Line)?.direction?.cross(pull)?.length ?: 1.0) <= tolerance.angular }
            val others = { edge: Edge -> users[edge].orEmpty().filter { it !== face } }
            face.name !in drafted && face.name !in carried && cylinder != null &&
                (cylinder.frame.z cross pull).length <= tolerance.angular && along.isNotEmpty() &&
                along.all { edge -> others(edge).isNotEmpty() && others(edge).all { carries(it, face, edge) } }
        }
        carried += more.map { it.name }
    } while (more.isNotEmpty())
    return carried
}

private class RuledDraftSurface(private val neutral: Frame, private val angle: Double, private val tolerance: Tolerance) {
    private val pull = neutral.z

    private class NeutralCurve(val curve: Curve, val sFrom: Double, val sTo: Double, val closed: Boolean)

    private class RulingContext(
        val nc: NeutralCurve,
        val sign: Double,
        val slope: Double,
        val hs: List<Double>,
        val h0: Double,
        val h1: Double,
    ) {
        val span: Double = nc.sTo - nc.sFrom
        val sMid: Double = (nc.sFrom + nc.sTo) * 0.5
        val sPad: Double = if (nc.closed) 0.0 else span * 0.5
        val low: Double = nc.sFrom - sPad
        val high: Double = nc.sTo + sPad
        val tStart: Vec3 = nc.curve.derivative(nc.sFrom)
        val tEnd: Vec3 = nc.curve.derivative(nc.sTo)
        val pStart: Vec3 = nc.curve.point(nc.sFrom)
        val pEnd: Vec3 = nc.curve.point(nc.sTo)
    }

    fun build(face: Face, within: Vec3): Pair<Surface, Boolean>? {
        val nc = neutralCurve(face, within) ?: return null
        val sign = outwardSign(face, within, nc) ?: return null
        val ctx = contextFor(face, nc, sign)
        return buildSurface(ctx)
    }

    private fun above(p: Vec3): Double = (p - neutral.origin) dot pull

    private fun level(v: Vec3): Vec3 = v - pull * (v dot pull)

    private fun leaned(out: Vec3): Vec3 = out * cos(angle) + pull * sin(angle)

    private fun neutralCurve(face: Face, within: Vec3): NeutralCurve? {
        val neutralEdge = face.edges.firstOrNull { edge ->
            abs(above(edge.startVertex.position)) <= tolerance.linear &&
                abs(above(edge.midpoint)) <= tolerance.linear &&
                abs(above(edge.endVertex.position)) <= tolerance.linear
        }
        val found = if (neutralEdge != null) {
            NeutralCurve(
                neutralEdge.curve,
                min(neutralEdge.start, neutralEdge.end),
                max(neutralEdge.start, neutralEdge.end),
                neutralEdge.isClosed,
            )
        } else {
            intersectedNeutralCurve(face, within)
        }
        return found?.takeIf { it.sTo - it.sFrom > tolerance.linear }
    }

    private fun intersectedNeutralCurve(face: Face, within: Vec3): NeutralCurve? {
        val box = face.bounds.grown(face.bounds.size.length)
        val meeting = intersect(face.surface, Plane(neutral), tolerance, box) as? SurfaceIntersection.Curves ?: return null
        val projected = within - pull * above(within)
        val curve = meeting.curves.minByOrNull { c -> c.point(c.parameter(projected)).distanceTo(projected) } ?: return null
        val period = curve.period
        return if (period != null) {
            NeutralCurve(curve, 0.0, period, true)
        } else {
            val ps = face.edges.flatMap { listOf(it.startVertex.position, it.midpoint) }
                .map { p -> curve.parameter(p - pull * above(p)) }
            NeutralCurve(curve, ps.min(), ps.max(), false)
        }
    }

    private fun outwardSign(face: Face, within: Vec3, nc: NeutralCurve): Double? {
        val sMid = (nc.sFrom + nc.sTo) * 0.5
        val rawUMid = nc.curve.derivative(sMid).takeIf { it.length > tolerance.linear }
            ?.let { (it.normalized() cross pull).takeIf { u -> u.length > tolerance.angular }?.normalized() }
        val refOut = level(face.normalAt(nc.curve.point(sMid))).takeIf { it.length > tolerance.angular }
            ?: level(face.normalAt(within)).takeIf { it.length > tolerance.angular }
        return if (rawUMid != null && refOut != null) if ((rawUMid dot refOut) >= 0.0) 1.0 else -1.0 else null
    }

    private fun contextFor(face: Face, nc: NeutralCurve, sign: Double): RulingContext {
        val half = 0.5
        val hs = face.edges.flatMap { listOf(it.startVertex.position, it.midpoint) }.map(::above)
        val hSpan = max(hs.max() - hs.min(), face.bounds.size.length * half)
        val hPad = hSpan * half
        return RulingContext(nc, sign, tan(angle), hs, min(hs.min(), 0.0) - hPad, max(hs.max(), 0.0) + hPad)
    }

    private fun uAt(curve: Curve, sign: Double, s: Double): Vec3 {
        val t = curve.derivative(s)
        val flat = t - pull * (t dot pull)
        return ((flat.normalized() cross pull) * sign).normalized()
    }

    private fun rAt(ctx: RulingContext, s: Double): Vec3 = pull - uAt(ctx.nc.curve, ctx.sign, s) * ctx.slope

    private fun buildSurface(ctx: RulingContext): Pair<Surface, Boolean>? {
        val rStart = rAt(ctx, ctx.nc.sFrom)
        val rEnd = rAt(ctx, ctx.nc.sTo)
        val pointAt = { s: Double, h: Double ->
            when {
                !ctx.nc.closed && s < ctx.nc.sFrom -> ctx.pStart + ctx.tStart * (s - ctx.nc.sFrom) + rStart * h
                !ctx.nc.closed && s > ctx.nc.sTo -> ctx.pEnd + ctx.tEnd * (s - ctx.nc.sTo) + rEnd * h
                else -> ctx.nc.curve.point(s) + rAt(ctx, s) * h
            }
        }
        val step = ctx.span * sqrt(tolerance.linear / max(ctx.span, 1.0)).coerceIn(1e-6, 1e-3)
        val derivAt = { s: Double, h: Double ->
            when {
                !ctx.nc.closed && s < ctx.nc.sFrom -> ctx.tStart
                !ctx.nc.closed && s > ctx.nc.sTo -> ctx.tEnd
                else -> {
                    val a = if (ctx.nc.closed) s - step else max(ctx.nc.sFrom, s - step)
                    val b = if (ctx.nc.closed) s + step else min(ctx.nc.sTo, s + step)
                    (pointAt(b, h) - pointAt(a, h)) / (b - a)
                }
            }
        }
        if (foldsPastEvolute(ctx, derivAt)) return null
        val breaks = if (ctx.nc.closed) emptyList() else listOf(ctx.nc.sFrom, ctx.nc.sTo).filter { it > ctx.low && it < ctx.high }
        val (c0, c1) = hermitesThrough(
            listOf(
                { s: Double -> pointAt(s, ctx.h0) } to { s: Double -> derivAt(s, ctx.h0) },
                { s: Double -> pointAt(s, ctx.h1) } to { s: Double -> derivAt(s, ctx.h1) },
            ),
            ctx.low,
            ctx.high,
            tolerance.linear,
            breaks,
        )
        val cubic = 3
        val net = c0.points.zip(c1.points) { a, b -> listOf(a, b) }
        val surface = BSplineSurface(cubic, 1, c0.knots, listOf(0.0, 0.0, 1.0, 1.0), net)
        val vMid = (((ctx.hs.min() + ctx.hs.max()) * 0.5) - ctx.h0) / (ctx.h1 - ctx.h0)
        val forward = (surface.normal(Vec2(ctx.sMid, vMid.coerceIn(0.0, 1.0))) dot leaned(uAt(ctx.nc.curve, ctx.sign, ctx.sMid))) > 0.0
        return surface to forward
    }

    private fun foldsPastEvolute(ctx: RulingContext, derivAt: (Double, Double) -> Vec3): Boolean {
        val half = 0.5
        val checkS = listOf(ctx.nc.sFrom, (ctx.nc.sFrom + ctx.sMid) * half, ctx.sMid, (ctx.sMid + ctx.nc.sTo) * half, ctx.nc.sTo)
        return checkS.any { s ->
            val tUnit = ctx.nc.curve.derivative(s).takeIf { it.length > tolerance.linear }?.normalized() ?: return true
            (derivAt(s, ctx.h0) dot tUnit) <= tolerance.linear || (derivAt(s, ctx.h1) dot tUnit) <= tolerance.linear
        }
    }
}
