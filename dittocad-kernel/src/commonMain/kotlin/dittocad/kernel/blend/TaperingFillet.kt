package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.bezierPatches
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.localUses
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs

private class Support(
    val face: Face,
    val use: Coedge,
    val base: BSplineSurface,
    val start: Double,
    val width: Double,
    val net: List<List<Vec3>>,
) {
    private val along = base.spanU.endInclusive - base.spanU.start

    fun uv(t: Double, v: Double) = Vec2(if (t == 1.0) base.spanU.endInclusive else base.spanU.start + along * t, v)

    fun offset(distance: Double) = OffsetSurface(base, if (face.forward) distance else -distance)

    fun rail(path: BSplineCurve): Coedge = Coedge(Edge(path, 0.0, 1.0, use.edge.startVertex, use.edge.endVertex), use.forward)

    fun changed(rail: Coedge) = face.withLoops(
        face.loops.map { loop -> Loop(loop.coedges.map { if (it.edge === use.edge) rail else it }) },
    )

    fun holds(path: ContactPolynomial, centre: ContactPolynomial, uv: List<Vec2>, radius: Double, eps: Double): Boolean {
        val u = uv.map { (it.x - base.spanU.start) / along }
        val v = uv.map { (it.y - start) / width }
        if ((u + v).any { it !in 0.0..1.0 } || u.zipWithNext().any { (x, y) -> x >= y }) return false
        fun onPatch(grid: List<List<Vec3>>) = ContactPolynomial.through(grid, u, v)
        val foot = onPatch(net)
        if ((foot - path).most() > eps) return false
        val spoke = centre - foot
        val onBall = spoke.dot(spoke).all { abs(it - radius * radius) <= eps * radius }
        val velocity = centre.derivative()
        val least = velocity.dot(velocity).min()
        val square = least > 0.0 && spoke.dot(velocity).all { it * it <= eps * eps * least }
        val du = onPatch(net.zipWithNext { a, b -> a.zip(b) { x, y -> y - x } })
        val dv = onPatch(net.map { row -> row.zipWithNext { a, b -> b - a } })
        val normal = du.cross(dv)
        val length = normal.dot(normal).least()
        val tilt = spoke.cross(normal).most()
        val tangent = length > 0.0 && tilt * tilt <= eps * eps * length
        return onBall && tangent && square
    }

    companion object {
        fun of(face: Face, use: Coedge, eps: Double): Support? {
            val surface = face.surface as? BSplineSurface ?: return null
            val loop = face.loops.singleOrNull() ?: return null
            val corners = listOf(surface.net.first(), surface.net.last()).flatMap { listOf(it.first(), it.last()) }
            val whole = loop.coedges.size == corners.size && corners.all { p ->
                loop.coedges.any { it.startVertex.position.distanceTo(p) <= eps }
            }
            if (!whole || surface.weights != null) return null
            val row = surface.bezierPatches?.singleOrNull() ?: return null
            val knots = surface.knotsV.distinct()
            val edge = use.edge
            val a = edge.startVertex.position
            val b = edge.endVertex.position
            val low = a.distanceTo(surface.net.first().first()) <= eps
            val net = (if (low) row.first() else row.last()).map { side ->
                (if (low) side else side.asReversed()).map { it.point }
            }
            fun offLine(i: Int) = net[i].first().distanceTo(a + (b - a) * (i.toDouble() / net.lastIndex)) > eps
            val start = if (low) knots.first() else knots.last()
            val end = if (low) knots[1] else knots[knots.lastIndex - 1]
            return if (net.indices.any(::offLine)) null else Support(face, use, surface, start, end - start, net)
        }
    }
}

private class RoundedStrip(
    private val edge: Edge,
    val first: BSplineCurve,
    val second: BSplineCurve,
    private val radius: Double,
    private val eps: Double,
) {
    private val across = first.points.zip(second.points)
    private val width = across.maxOf { (x, y) -> x.distanceTo(y) }

    // The short arc rises at most chord² / (4r) above the chord, including at a vanishing end.
    private val margin = width / (4 * radius)
    private val hull = across.flatMap { (x, y) ->
        val sag = x.distanceTo(y) * margin
        listOf(x to sag, y to sag)
    }
    val bounds = Aabb.of(first.points + second.points).grown(width * margin + eps)

    fun ordered(): Boolean {
        val chord = first.point(0.5) - second.point(0.5)
        if (chord.length <= eps || width >= 2.0 * radius) return false
        val axis = edge.endVertex.position - edge.startVertex.position
        return across.drop(1).dropLast(1).all { (x, y) -> ((x - y) dot chord) > 0.0 } &&
            listOf(first, second).all { path -> path.points.zipWithNext().all { (x, y) -> ((y - x) dot axis) > 0.0 } }
    }

    private fun beyond(point: Vec3, normal: Vec3, gap: Double): Boolean = hull.all { (p, sag) -> ((p - point) dot normal) >= sag + gap }

    private fun beyondSpline(surface: BSplineSurface): Boolean {
        val foot = surface.point(surface.parameters(edge.midpoint))
        val away = edge.midpoint - foot
        if (away.length <= eps) return false
        val axis = away.normalized()
        val support = surface.net.maxOf { row -> row.maxOf { (it - foot) dot axis } }
        return beyond(foot, axis, support + eps)
    }

    fun clear(face: Face): Boolean {
        val surface = face.surface
        return when (surface) {
            is BSplineSurface -> beyondSpline(surface)
            is Plane, is Cylinder, is Cone, is Torus -> {
                val reach = hull.maxOf { (p, sag) -> p.distanceTo(edge.midpoint) + sag }
                abs(surface.signedDistance(edge.midpoint)) > reach + eps || beyondEnd(face)
            }
            else -> false
        }
    }

    private fun beyondEnd(face: Face): Boolean {
        val surface = face.surface
        val end = listOf(edge.startVertex, edge.endVertex).singleOrNull { v ->
            face.edges.any { it.startVertex === v || it.endVertex === v }
        } ?: return false
        val p = end.position
        // Only the outside of a torus has a supporting tangent plane.
        val inside = surface is Torus && ((p - surface.frame.origin) cross surface.frame.z).length < surface.major
        if (inside || abs(surface.signedDistance(p)) > eps) return false
        val normal = surface.normal(surface.parameters(p))
        return beyond(p, normal, -eps) || (surface is Plane && beyond(p, -normal, -eps))
    }
}

private data class Contact(val t: Double, val params: Vec3, val centre: Vec3, val first: Vec3, val second: Vec3)

private class RollingSeam(private val a: Support, private val b: Support, private val distance: Double, private val eps: Double) {
    private val first = a.offset(distance)
    private val second = b.offset(distance)
    private val radius = abs(distance)

    // Fix the first u and intersect the two offsets in the three remaining parameters.
    private tailrec fun contact(
        t: Double,
        params: Vec3 = Vec3(a.start, b.uv(t, b.start).x, b.start),
        last: Double = Double.POSITIVE_INFINITY,
    ): Contact? {
        val x = a.uv(t, params.x)
        val y = Vec2(params.y, params.z)
        if (x.y !in a.base.spanV || y.y !in b.base.spanV || y.x !in b.base.spanU) return null
        val centre = first.point(x)
        val gap = second.point(y) - centre
        val miss = gap.length
        val end = t == 0.0 || t == 1.0
        if (end || miss == 0.0 || miss >= last) {
            val regular = (first.normal(x) dot a.base.normal(x)) > 0.0 && (second.normal(y) dot b.base.normal(y)) > 0.0
            return if (miss <= eps && regular) Contact(t, params, centre, a.base.point(x), b.base.point(y)) else null
        }
        val d = first.derivatives(x).second
        val (e, f) = second.derivatives(y)
        val det = d dot (e cross f)
        val shift = Vec3(gap dot (e cross f), gap dot (d cross f), gap dot (e cross d))
        return if (det == 0.0 || !miss.isFinite()) null else contact(t, params + shift / det, miss)
    }

    private class Span(val end: Double, val centre: ContactPolynomial, val first: ContactPolynomial, val second: ContactPolynomial)

    private fun spans(left: Contact, right: Contact): List<Span>? {
        val step = (right.t - left.t) / 3.0
        val low = contact(left.t + step) ?: return null
        val high = contact(right.t - step) ?: return null
        return fitted(listOf(left, low, high, right), step)
    }

    private fun fitted(values: List<Contact>, step: Double): List<Span>? {
        val left = values.first()
        val right = values.last()
        fun cubic(read: (Contact) -> Vec3) = ContactPolynomial.cubic(values.map(read))
        val centre = cubic(Contact::centre)
        val firstPath = cubic(Contact::first)
        val secondPath = cubic(Contact::second)
        val p = cubic(Contact::params).points
        val x = p.mapIndexed { i, point -> a.uv(if (i == p.lastIndex) right.t else left.t + i * step, point.x) }
        val y = p.map { Vec2(it.y, it.z) }
        if (a.holds(firstPath, centre, x, radius, eps) && b.holds(secondPath, centre, y, radius, eps)) {
            val velocity = centre.derivative()
            val regular = velocity.derivative().most() * radius < velocity.dot(velocity).min()
            return if (regular) listOf(Span(right.t, centre, firstPath, secondPath)) else null
        }
        return divided(left, right)
    }

    private fun divided(left: Contact, right: Contact): List<Span>? {
        val half = (left.t + right.t) / 2
        if (half == left.t || half == right.t || left.first.distanceTo(right.first) <= eps) return null
        val mid = contact(half) ?: return null
        return spans(left, mid)?.let { firstHalf -> spans(mid, right)?.let { firstHalf + it } }
    }

    fun made(body: Body, name: String, tolerance: Tolerance, near: (Aabb) -> List<Face>): Body? {
        val pieces = spans(contact(0.0) ?: return null, contact(1.0) ?: return null) ?: return null
        val degree = pieces.first().centre.points.lastIndex
        val knots = List(degree + 1) { 0.0 } + pieces.flatMap { span -> List(degree) { span.end } } + 1.0
        fun path(select: (Span) -> ContactPolynomial) = BSplineCurve(
            degree,
            knots,
            listOf(select(pieces.first()).points.first()) + pieces.flatMap { select(it).points.drop(1) },
        )
        val spine = path(Span::centre)
        val strip = RoundedStrip(a.use.edge, path(Span::first), path(Span::second), radius, tolerance.linear)
        if (!strip.ordered()) return null
        if (near(strip.bounds).any { it !== a.face && it !== b.face && !strip.clear(it) }) return null
        val x = a.rail(strip.first)
        val y = b.rail(strip.second)
        val label = listOf(a.face, b.face).map { it.name.value }.sorted().joinToString("|", "$name[", "]")
        val pipe = Pipe(spine, radius, a.base, -PI)
        val patch = Face(pipe, distance < 0.0, listOf(Loop(listOf(x.reversed(), y.reversed()))), FaceName(label))
        val local = mapOf(a.face to listOf(a.changed(x)), b.face to listOf(b.changed(y)))
        val made = carriedBody(body, local, listOf(patch))
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }
}

internal fun taperingFillet(
    body: Body,
    edge: Edge,
    radius: Double,
    name: String,
    tolerance: Tolerance,
    near: (Aabb) -> List<Face> = { body.facesMeeting(it, tolerance.linear) },
): Body? {
    if (edge.curve !is Line) return null
    val uses = body.localUses(edge).takeIf { it.size == 2 } ?: return null
    // Split the linear tolerance between the two rails, the centre and the projection onto its normal plane.
    val eps = tolerance.linear / 4
    val a = Support.of(uses.first().first, uses.first().second, eps) ?: return null
    val b = Support.of(uses.last().first, uses.last().second, eps) ?: return null
    return outcomeOf {
        val v = b.base.derivatives(b.uv(0.5, b.start)).second * b.width
        val turn = a.face.normalAt(edge.midpoint) dot v
        if (abs(turn) <= eps) return@outcomeOf null
        val distance = if (turn < 0.0) -radius else radius
        RollingSeam(a, b, distance, eps).made(body, name, tolerance, near)
    }.orNull()
}
