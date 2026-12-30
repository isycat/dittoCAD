package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.LEAST_HANDOVER
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Touch
import dittocad.kernel.geometry.TubeSeam
import dittocad.kernel.geometry.branchToward
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.max

/**
 * Two blends of one kind sharing face `s` at a corner of three faces, any of them on curved faces or edges or of varying
 * radius: each touches `s` along its contact, so the two surfaces touch where those contacts cross, and their seam is
 * the branch of their meeting leaving that point, down to the edge `g` between their other faces. Two chamfers cross
 * there instead, and their seam is the branch of their crossing between the same two points. Where they reach `g`
 * unevenly, the seam ends on the nearer one's contact with its other face, and that face cuts the farther one on to
 * where it reaches `g`, as two fillets of one radius do.
 */
internal class TouchingMitre(
    private val vertex: Vertex,
    private val a: Ending,
    private val b: Ending,
    between: (Face, Face) -> Edge,
    private val tolerance: Tolerance,
    /** How far an edge of the body lies off its faces, as a file's may. */
    stray: (Edge) -> Double = { 0.0 },
) {
    private val s = listOf(a.first, a.second).single { it === b.first || it === b.second }
    private val x = other(a, s)
    private val y = other(b, s)
    private val g = between(x, y)
    private val reach = maxOf(a.size, b.size) * MITRE_REACH
    private val names = listOf(s, x, y).map(Face::name)

    /** How nearly a contact meets `g`: as nearly as the file laid `g` on the faces the contacts lie on. */
    private val onG = tolerance.copy(linear = maxOf(tolerance.linear, stray(g)))

    private fun other(ending: Ending, face: Face) = if (face === ending.first) ending.second else ending.first

    /**
     * Where both blends are balls of one radius rolling on `s`, flat, along lines, circles or ellipses a radius below
     * it: where their paths meet, nearest the contacts' meeting, and the paths. Their seam is then a [TubeSeam], which
     * follows it from there however flatly the two leave each other, as where the paths touch. Null otherwise.
     */
    private val tubes: Tubes? by lazy { tubesOf() }

    private class Tubes(val first: Curve, val second: Curve, val frame: Frame, val start: Vec3)

    /** Whether both blends are balls of one size, as [tubes] asks. */
    private val balls: Boolean get() = !a.flat && !b.flat && abs(a.size - b.size) <= tolerance.linear

    private fun tubesOf(): Tubes? {
        val plane = s.surface as? Plane
        val paths = pathOf(a.surface, a.size)?.let { first -> pathOf(b.surface, b.size)?.let { first to it } }?.takeIf { balls }
        if (plane == null || paths == null) return null
        val (first, second) = paths
        val up = plane.frame.z * (if (s.forward) 1.0 else -1.0)
        val near = crossing(a.contactOn(s), b.contactOn(s))
        // Both paths lie a radius below the face, in planes square to its normal.
        val below = { path: Curve ->
            List(PATH_PROBES) { path.point(path.parameter(near) + it) }.all { p ->
                abs(plane.signedDistance(p) * (if (s.forward) 1.0 else -1.0) + a.size) <= tolerance.linear
            }
        }
        val met = TubeSeam.meeting(first, second, up, first.parameter(near), second.parameter(near), tolerance)
            ?.takeIf { below(first) && below(second) }?.let { (t1, t2) ->
                first.point(t1).takeIf {
                    it.distanceTo(second.point(t2)) <=
                        tolerance.linear
                }
            }
        return met?.let { Tubes(first, second, Frame.fromZ(it, up), it + up * a.size) }
    }

    /** The line, circle or ellipse a ball of [size] rolls along, where [surface] is the tube it sweeps; null otherwise. */
    private fun pathOf(surface: Surface, size: Double): Curve? = when (surface) {
        is Cylinder -> Line(surface.frame.origin, surface.frame.z).takeIf { abs(surface.radius - size) <= tolerance.linear }
        is Pipe -> surface.spine.takeIf { abs(surface.radius - size) <= tolerance.linear && (it is Line || it is Circle || it is Ellipse) }
        else -> null
    }

    /** The way along the face's plane from [path] towards the other face of [ending]'s blend, as a [TubeSeam] side. */
    private fun sideOf(path: Curve, ending: Ending, tubes: Tubes): Double {
        val t = path.parameter(tubes.start)
        val across = tubes.frame.z cross path.derivative(t)
        val wall = ending.contactOn(other(ending, s)).let { it.point(it.parameter(path.point(t))) }
        return if (((wall - path.point(t)) dot across) >= 0.0) 1.0 else -1.0
    }

    fun joint(): Joint {
        if (convex(a) != convex(b)) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a convex and a concave blend on curved edges or of varying radius meeting at a corner are not built yet",
                listOf(vertex.position),
                names,
            )
        }
        val start = Vertex(tubes?.start ?: crossing(a.contactOn(s), b.contactOn(s)))
        // Past the far edge of the face they share, the two would meet off the body, and be cut off by what lies there.
        if (s.locate(start.position, tolerance) == Containment.OUTSIDE) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, NOT_REACHING, listOf(start.position), names)
        }
        val onX = crossingNear(a.contactOn(x), g.curve, vertex.position, onG)
        val onY = crossingNear(b.contactOn(y), g.curve, vertex.position, onG)
        val (reachX, reachY) = alongG(onX) to alongG(onY)
        return when {
            abs(reachX - reachY) <= tolerance.linear -> {
                val foot = Vertex(onX)
                val seam = along(seam(start, foot.position), start, foot, vertex.position)
                Joint(
                    ends = mapOf(g to foot),
                    contacts = mapOf((a.edge to s) to start, (b.edge to s) to start, (a.edge to x) to foot, (b.edge to y) to foot),
                    blendEnds = mapOf(a.edge to listOf(seam), b.edge to listOf(seam)),
                )
            }
            reachX < reachY -> overrun(start, a, b, onY)
            else -> overrun(start, b, a, onX)
        }
    }

    /** How far along `g` from the corner [p] lies, measured by `g`'s parameter, the way `g` leaves the corner. */
    private fun alongG(p: Vec3): Double {
        val away = if (g.startVertex === vertex) 1.0 else -1.0
        val from = g.curve.parameter(vertex.position)
        val period = g.curve.period
        val step = g.curve.parameter(p) - from
        return away * (period?.let { wrapped(step, -it / 2, it) } ?: step) * g.curve.derivative(from).length
    }

    /** Whether [ending]'s edge is convex: its contact on `s` lies behind its other face's tangent plane at the edge. */
    private fun convex(ending: Ending): Boolean {
        val contact = ending.contactOn(s).let { it.point(it.parameter(vertex.position)) }
        val foot = ending.edge.curve.let { it.point(it.parameter(contact)) }
        return (other(ending, s).normalAt(foot) dot (contact - foot)) < 0.0
    }

    private fun crossing(first: Curve, second: Curve): Vec3 = crossingNear(first, second, vertex.position, tolerance)

    /**
     * The branch of the two blends' meeting that leaves their touching point [start] towards [to], traced only about the
     * two: the surfaces may touch again further on, as a rim's torus and a straight fillet's cylinder do where both are
     * level two radii below the face they share.
     */
    private fun seam(start: Vertex, to: Vec3): Curve {
        // Chamfers do not touch where their contacts cross: they cross there, at the angle between their surfaces.
        if (a.flat && b.flat) return between(a.surface, b.surface, start.position, to, tolerance)
        tubes?.let { tubes ->
            return TubeSeam(
                tubes.first,
                tubes.second,
                tubes.frame,
                a.size,
                sideOf(tubes.first, a, tubes),
                sideOf(tubes.second, b, tubes),
                start.position,
                to,
            )
        }
        return touchingSeam(a.surface, b.surface, start.position, to, tolerance)
    }

    /** The seam ends on [near]'s contact with its other face, which cuts [far] on to [farFoot] on `g`. */
    private fun overrun(start: Vertex, near: Ending, far: Ending, farFoot: Vec3): Joint {
        val nearFace = other(near, s)
        val farFace = other(far, s)
        val contact = near.contactOn(nearFace)
        val around = contact.parameter(vertex.position)
        val window = reach / maxOf(contact.derivative(around).length, tolerance.linear)
        val traced = (contact as? ContactCurve)?.takeIf { it.spine is IntersectionCurve }
        val from = traced?.held(around - window) ?: (around - window)
        val to = traced?.held(around + window) ?: (around + window)
        val meeting = Vertex(
            curveSurfaceContact(contact, from, to, far.surface, tolerance).parameters.map(contact::point)
                .minByOrNull { it.distanceTo(vertex.position) }
                ?: fail(FailureKind.INVALID_INPUT, "two blends at a corner miss each other", listOf(vertex.position), names),
        )
        val foot = Vertex(farFoot)
        val seam = along(seam(start, meeting.position), start, meeting, vertex.position)
        val ends = listOf(meeting.position, foot.position)
        val section = sectionNear(far.surface, nearFace.surface, meeting.position, far.size, tolerance, ends)
        val cut = along(section, meeting, foot, vertex.position)
        return Joint(
            ends = mapOf(g to foot),
            contacts = mapOf(
                (near.edge to s) to start,
                (far.edge to s) to start,
                (near.edge to nearFace) to meeting,
                (far.edge to farFace) to foot,
            ),
            links = mapOf(nearFace to listOf(cut)),
            blendEnds = mapOf(near.edge to listOf(seam), far.edge to listOf(seam, cut)),
        )
    }

    private companion object {
        const val MITRE_REACH = 8.0

        /** The parameter steps at which a path is checked to lie a radius below the face, from where the contacts meet. */
        const val PATH_PROBES = 3
    }
}

/**
 * The branch of [first] and [second]'s meeting that leaves [start], where they touch, towards [to], traced only about
 * the two, within half their distance again on every side.
 */
internal fun touchingSeam(first: Surface, second: Surface, start: Vec3, to: Vec3, tolerance: Tolerance = Tolerance.DEFAULT): Curve {
    val margin = Vec3(1.0, 1.0, 1.0) * (start.distanceTo(to) * SEAM_MARGIN)
    val low = Vec3(minOf(start.x, to.x), minOf(start.y, to.y), minOf(start.z, to.z)) - margin
    val high = Vec3(maxOf(start.x, to.x), maxOf(start.y, to.y), maxOf(start.z, to.z)) + margin
    val meeting = Meeting(first, second)
    val touch = Touch(first, second, start)
    val branch = try {
        branchToward(meeting, touch, to - start, Aabb(low, high), to)
    } catch (_: IllegalArgumentException) {
        null
    }
    // Two tubes that all but touch along a curve may part along it and cross at [to] on another branch.
    val on = maxOf(abs(first.signedDistance(to)), abs(second.signedDistance(to))) <= tolerance.linear
    if (branch != null && on && branch.point(branch.parameter(to)).distanceTo(to) > LOOSEST_FIT) unjoined(start, to)
    return branch
        ?: fittedTouchingSeam(first to second, touch, start to to, tolerance)
        ?: unjoined(start, to)
}

private fun unjoined(start: Vec3, to: Vec3): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "two blends at a corner do not meet along one curve between their ends",
    listOf(start, to),
)

// A seam shorter than the handover from the tangent plane has no transverse part to trace.
internal fun filletSeam(first: Surface, second: Surface, start: Vec3, to: Vec3, tolerance: Tolerance): Curve {
    if (Meeting(first, second).crossingSine(to) < LEAST_HANDOVER) {
        fittedTouchingSeam(first to second, Touch(first, second, start), start to to, tolerance)?.let { return it }
    }
    return touchingSeam(first, second, start, to, tolerance)
}

private fun fittedTouchingSeam(surfaces: Pair<Surface, Surface>, touch: Touch, ends: Pair<Vec3, Vec3>, tolerance: Tolerance): Curve? {
    val (first, second) = surfaces
    val (start, to) = ends
    val chord = to - start
    val way = touch.directions.maxByOrNull { it dot chord }?.takeIf { chord.length > tolerance.linear } ?: return null
    val quarter = 0.25
    val half = 0.5
    val threeQuarters = 0.75
    val two = 2.0
    val cache = LinkedHashMap<Double, Vec3?>()
    val ptAt = { s: Double ->
        cache.getOrPut(s) {
            stillWanted()
            when {
                s <= 0.0 -> start
                s >= 1.0 -> to
                else -> projectOntoMeeting(first, second, start + chord * s, tolerance)
            }
        }
    }
    if (listOf(quarter, half, threeQuarters).any { ptAt(it) == null }) return null
    var broken = false
    val pt = { s: Double ->
        ptAt(s) ?: run {
            broken = true
            start + chord * s
        }
    }
    val dv = { s: Double ->
        if (s <= 0.0) {
            way * (chord dot way)
        } else {
            val p = pt(s)
            val tang = first.normal(first.parameters(p)) cross second.normal(second.parameters(p))
            if (tang.length > tolerance.angular) {
                val u = tang.normalized()
                u * (chord dot u)
            } else {
                way * (chord dot way)
            }
        }
    }
    val curve = hermitesThrough(listOf(pt to dv), 0.0, 1.0, tolerance.linear).single()
    val mid = curve.point(half)
    val midErr = max(abs(first.signedDistance(mid)), abs(second.signedDistance(mid)))
    val endErr = curve.point(0.0).distanceTo(start) + curve.point(1.0).distanceTo(to)
    return curve.takeIf { !broken && midErr <= tolerance.linear && endErr <= tolerance.linear * two }
}

private fun projectOntoMeeting(first: Surface, second: Surface, seed: Vec3, tolerance: Tolerance): Vec3? {
    val tight = tolerance.linear * tolerance.linear
    val angSq = tolerance.angular * tolerance.angular
    var q = seed
    var curGap = max(abs(first.signedDistance(q)), abs(second.signedDistance(q)))
    var advancing = true
    while (advancing) {
        val uv1 = first.parameters(q)
        val uv2 = second.parameters(q)
        val n1 = first.normal(uv1)
        val n2 = second.normal(uv2)
        val f1 = (q - first.point(uv1)) dot n1
        val f2 = (q - second.point(uv2)) dot n2
        val d = n1 dot n2
        val det = 1.0 - d * d
        if (max(abs(f1), abs(f2)) > tight && det > angSq) {
            val next = q - n1 * ((f1 - d * f2) / det) - n2 * ((f2 - d * f1) / det)
            val nextGap = max(abs(first.signedDistance(next)), abs(second.signedDistance(next)))
            if (nextGap < curGap) {
                q = next
                curGap = nextGap
            } else {
                advancing = false
            }
        } else {
            advancing = false
        }
    }
    return q.takeIf { curGap <= tolerance.linear }
}

private const val SEAM_MARGIN = 0.5
