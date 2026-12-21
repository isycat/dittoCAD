package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.abs

// When the groove continues as tangent walls, stop the selected round at its own seam.
internal fun Corners.grooveEnd(vertex: Vertex, ending: Ending, turns: List<Turn>, faces: List<Face>): Joint? {
    if (ending.flat || (ending.centre == null && ending.surface !is Torus)) return null
    val smooth = listOf(ending.first, ending.second).singleOrNull { !it.forward && it.surface is Cylinder } ?: return null
    val support = if (smooth === ending.first) ending.second else ending.first
    if (support.surface !is Plane && support.surface !is Cone) return null
    val next = faces.singleOrNull { it !== smooth && it !== support } ?: return null
    return if (next.surface is Plane && touchingAt(smooth, next, vertex.position, ending.size, fit)) {
        jointAtSeam(vertex, ending, turns, faces)
    } else {
        null
    }
}

// An oblique edge crosses a straight join between tangent faces. Cut the fillet through the join, normal to those faces.
internal fun Corners.seamStop(vertex: Vertex, ending: Ending, turns: List<Turn>, faces: List<Face>): Joint? {
    if (ending.centre == null) return null
    val next = faces.singleOrNull { it !== ending.first && it !== ending.second } ?: return null
    val smooth = listOf(ending.first, ending.second).singleOrNull { touchingAt(it, next, vertex.position, ending.size, fit) }
        ?: return null
    val common = if (smooth === ending.first) ending.second else ending.first
    return if (opensOntoFloor(smooth, next, common)) null else jointAtSeam(vertex, ending, turns, faces)
}

private fun opensOntoFloor(smooth: Face, next: Face, common: Face): Boolean {
    val concaveRound = !smooth.forward && smooth.surface is Cylinder
    return concaveRound && next.surface is Plane && common.forward && common.surface is Cylinder
}

private fun Corners.jointAtSeam(vertex: Vertex, ending: Ending, turns: List<Turn>, faces: List<Face>): Joint? {
    if (faces.size != CORNER_FACES || turns.size != CORNER_FACES) return null
    val next = faces.singleOrNull { it !== ending.first && it !== ending.second } ?: return null
    val smooth = listOf(ending.first, ending.second).singleOrNull { touchingAt(it, next, vertex.position, ending.size, fit) }
        ?: return null
    val turn = turns.singleOrNull { it.face === smooth } ?: return null
    val seam = listOf(turn.arriving.edge, turn.leaving.edge).singleOrNull { it !== ending.edge } ?: return null
    if (isBlended(seam)) return null
    val plane = stoppingPlane(ending.edge, vertex, smooth, seam.curve) ?: return null
    val join = TangentJoin(smooth, next, seam, seam.curve, plane)
    return outcomeOf { stopped(ending, vertex, join, cornerName(faces)) }.orNull()
}

private fun Corners.stopped(ending: Ending, vertex: Vertex, join: TangentJoin, corner: FaceName): Joint? {
    if (join.curve !is Line || touchingAt(join.smooth, join.next, join.seam.midpoint, ending.size, fit)) {
        val normal = closedAtJoin(ending, vertex, join, corner)
        val cap = normal?.blendEnds?.get(ending.edge)?.singleOrNull() ?: return null
        val ruled = join.smooth.surface is BSplineSurface && join.next.surface is BSplineSurface
        if (!ruled || reachesContacts(ending, cap)) return normal
    }
    return stoppedOnRuling(ending, vertex, join, corner)
}

private class TangentJoin(val smooth: Face, val next: Face, val seam: Edge, val curve: Curve, val plane: Plane)

private fun Corners.stoppingPlane(edge: Edge, vertex: Vertex, smooth: Face, curve: Curve): Plane? {
    val into = if (edge.startVertex === vertex) edge.curve.derivative(edge.start) else -edge.curve.derivative(edge.end)
    val normal = when (curve) {
        is Line -> smooth.normalAt(vertex.position) cross curve.direction
        is Circle -> curve.frame.z
        is Ellipse -> curve.frame.z
        else -> return null
    }
    val rate = into.normalized() dot normal
    if (abs(rate) <= tolerance.angular) return null
    return Plane(Frame.fromZ(vertex.position, if (rate > 0.0) normal else -normal))
}

private fun Corners.closedAtJoin(ending: Ending, vertex: Vertex, join: TangentJoin, corner: FaceName): Joint? = with(join) {
    val at = vertex.position
    val common = if (smooth === ending.first) ending.second else ending.first
    val cut = { face: Face -> Vertex(crossingNear(ending.contactOn(face), plane, at, ending.size, tolerance)) }
    seamCap(ending, vertex, join, corner, SeamCut(cut(smooth), cut(common), plane))
}

private data class SeamCut(val foot: Vertex, val other: Vertex, val plane: Plane)

private fun Corners.seamCap(ending: Ending, vertex: Vertex, join: TangentJoin, corner: FaceName, cut: SeamCut): Joint? = with(join) {
    val edge = ending.edge
    val at = vertex.position
    val common = if (smooth === ending.first) ending.second else ending.first
    val (foot, other, plane) = cut
    val onSeam = seam.curve.point(seam.parameterOf(foot.position))
    val seamFit = maxOf(fit.linear, abs(smooth.surface.signedDistance(onSeam)) + tolerance.linear)
    if (seam.distanceTo(foot.position) > seamFit || common.locate(other.position, fit) != Containment.INSIDE) {
        return@with null
    }
    val border = along(curve, vertex, foot, at)
    if (plane !== join.plane && abs(plane.signedDistance(border.midpoint)) > fit.linear) return@with null
    val cutOnCommon = sectionNear(common.surface, plane, at, ending.size, tolerance, listOf(at, other.position))
    val side = along(cutOnCommon, vertex, other, at)
    if (common.locate(side.midpoint, fit) != Containment.INSIDE) return@with null
    val cap = seamSection(ending, plane, foot, other)
    val forward = ((cap.midpoint - at) dot (smooth.normalAt(at) + common.normalAt(at))) < 0.0
    val end = if (edge.startVertex === vertex) "start" else "end"
    val label = FaceName("${corner.value}.$end")
    val loop = closedLoop(listOf(cap, border, side), plane, forward)
    Joint(
        ends = mapOf(seam to foot),
        contacts = mapOf((edge to smooth) to foot, (edge to common) to other),
        links = mapOf(next to listOf(border), common to listOf(side)),
        blendEnds = mapOf(edge to listOf(cap)),
        corners = listOf(Face(plane, forward, listOf(loop), label)),
    )
}

private fun Corners.seamSection(ending: Ending, plane: Plane, a: Vertex, b: Vertex): Edge {
    val surface = ending.surface
    val at = plane.frame.origin
    if (surface !is Pipe) {
        val cut = sectionNear(surface, plane, at, ending.size, tolerance, listOf(a.position, b.position))
        return along(cut, a, b, at)
    }
    val start = surface.parameters(a.position)
    val to = start.y + wrapped(surface.parameters(b.position).y - start.y, -PI, TWO_PI)
    val direct = Edge(SectionAcross(surface, plane, start.x, start.y, to), 0.0, 1.0, a, b)
    if (surface.varies || reachesContacts(ending, direct)) return direct
    return pipePlaneSection(surface, plane, a, b, tolerance) ?: direct
}

/**
 * The curve where [pipe] crosses [plane] between [a] and [b]: at each ring angle between theirs, Newton's steps along
 * the spine find the spine parameter lying on the plane, and implicit differentiation gives the exact tangent, fitted
 * as a cubic B-spline within [tolerance]. Null where the plane runs parallel to the spine there.
 */
internal fun pipePlaneSection(pipe: Pipe, plane: Plane, a: Vertex, b: Vertex, tolerance: Tolerance): Edge? = outcomeOf {
    val uv0 = pipe.parameters(a.position)
    val uv1 = pipe.parameters(b.position)
    val v0 = uv0.y
    val v1 = v0 + wrapped(uv1.y - v0, -PI, TWO_PI)
    val span = v1 - v0
    val normal = plane.frame.z
    val origin = plane.frame.origin
    val memo = LinkedHashMap<Double, Pair<Vec3, Vec3>>()
    val at = { angle: Double ->
        memo.getOrPut(angle) {
            val share = if (abs(span) > tolerance.angular) (angle - v0) / span else 0.0
            val guess = uv0.x + (uv1.x - uv0.x) * share
            val u = newton(
                guess,
                { s -> (pipe.point(Vec2(s, angle)) - origin) dot normal },
                { s -> pipe.spine.derivative(s) dot normal },
                tolerance,
            ) ?: newton(
                guess,
                { s -> (pipe.point(Vec2(s, angle)) - origin) dot normal },
                { s -> pipe.derivatives(Vec2(s, angle)).first dot normal },
                tolerance,
            ) ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "pipe does not cross plane", listOf(a.position))
            val uv = Vec2(u, angle)
            val (du, dv) = pipe.derivatives(uv)
            val rate = du dot normal
            if (abs(rate) <= tolerance.angular) {
                fail(FailureKind.UNSUPPORTED_GEOMETRY, "pipe runs along plane", listOf(a.position))
            }
            pipe.point(uv) to (dv - du * ((dv dot normal) / rate))
        }
    }
    val (low, high) = minOf(v0, v1) to maxOf(v0, v1)
    val spline = hermiteThrough({ at(it).first }, { at(it).second }, low, high, tolerance.linear)
    if (v0 < v1) Edge(spline, low, high, a, b) else Edge(spline, low, high, b, a)
}.orNull()

private fun Corners.reachesContacts(ending: Ending, cap: Edge): Boolean =
    cap.startVertex.position.distanceTo(cap.curve.point(cap.start)) <= fit.linear &&
        cap.endVertex.position.distanceTo(cap.curve.point(cap.end)) <= fit.linear &&
        abs(ending.surface.signedDistance(cap.midpoint)) <= fit.linear

// At a straight seam that is tangent only at its end, one ball fixes both contacts and the corner fixes the cut.
private fun Corners.stoppedOnRuling(ending: Ending, vertex: Vertex, join: TangentJoin, corner: FaceName): Joint? {
    val pipe = ending.surface as? Pipe ?: return null
    if (pipe.varies || join.smooth.surface !is BSplineSurface || join.next.surface !is BSplineSurface) return null
    val support = if (join.smooth === ending.first) ending.second else ending.first
    val rails = listOf(join.smooth, support).mapNotNull { face ->
        (ending.contactOn(face) as? ContactCurve)?.takeIf { it.spine === pipe.spine }
    }
    return if (rails.size == 2) {
        val first = rails.first()
        val point = crossingNear(first, join.plane, vertex.position, ending.size, tolerance)
        val station = first.parameter(point)
        val centre = pipe.spine.point(station)
        val (a, b) = rails.map { Vertex(it.point(station)) }
        val onBall = listOf(a, b).all { abs(centre.distanceTo(it.position) - ending.size) <= fit.linear }
        val plane = throughContacts(vertex, a, b, join.plane)
        if (onBall && plane != null) seamCap(ending, vertex, join, corner, SeamCut(a, b, plane)) else null
    } else {
        null
    }
}

private fun Corners.throughContacts(vertex: Vertex, a: Vertex, b: Vertex, towards: Plane): Plane? {
    val at = vertex.position
    val u = a.position - at
    val v = b.position - at
    if (minOf(u.length, v.length) <= fit.linear) return null
    val normal = u cross v
    val rate = normal dot towards.frame.z
    if (abs(rate) <= tolerance.angular * u.length * v.length) return null
    return Plane(Frame.fromZ(at, if (rate > 0) normal else -normal))
}

internal fun Corners.stoppedOnPair(vertex: Vertex, ending: Ending, fan: List<Pair<Face, Edge>>, last: Edge): Joint? {
    val pipe = ending.surface is Pipe && !ending.flat
    if (!pipe || fan.size != 2 || isBlended(fan.last().second)) return null
    val sides = listOf(Seam(ending.first, fan.first().second, fan.first().first), Seam(ending.second, last, fan.last().first))
    val continued = sides.all { (wall, seam, next) ->
        !isBlended(seam) && touchingAt(wall, next, vertex.position, ending.size, fit)
    }
    return when {
        !continued || sides.none { it.wall.surface is BSplineSurface } -> null
        sides.all { it.seam.curve is Line } -> outcomeOf { pairedCap(vertex, ending, sides) }.orNull()
        else -> outcomeOf { pairedCurvedCap(vertex, ending, sides) }.orNull()
    }
}

private data class Seam(val wall: Face, val seam: Edge, val next: Face)

private fun Corners.pairedCurvedCap(vertex: Vertex, ending: Ending, sides: List<Seam>): Joint? {
    val at = vertex.position
    fun lead(edge: Edge) = if (edge.startVertex === vertex) edge.curve.derivative(edge.start) else -edge.curve.derivative(edge.end)
    val rate = (lead(sides.first().seam) cross lead(sides.last().seam)) dot lead(ending.edge).normalized()
    if (abs(rate) <= tolerance.angular) return null
    val ends = sides.mapNotNull { (wall, seam) ->
        seamHit(ending, wall, seam, at)
            ?.takeIf { seam.distanceTo(it) <= fit.linear && it.distanceTo(at) > fit.linear }
            ?.let(::Vertex)
    }
    val borders = ends.takeIf { it.size == sides.size }?.let { found ->
        sides.zip(found) { side, end -> along(side.seam.curve, vertex, end, at) }
    }?.takeIf { it.all(::isTightEdge) } ?: return null
    val surface = translationalCap(vertex, borders, tolerance)
    val corner = cornerName(listOf(ending.first, ending.second) + sides.map(Seam::next))
    val cut = sectionNear(ending.surface, surface, at, ending.size, tolerance, ends.map(Vertex::position))
    val cap = along(cut, ends.first(), ends.last(), at)
    return if (!reachesContacts(ending, cap) || !isTightEdge(cap)) {
        null
    } else {
        val intoEdge = (surface.normal(surface.parameters(at)) dot lead(ending.edge)) > 0.0
        val convex = ((cap.midpoint - at) dot (ending.first.normalAt(at) + ending.second.normalAt(at))) < 0.0
        val forward = if (intoEdge) convex else !convex
        val loop = closedLoop(borders + cap, surface, forward)
        Joint(
            ends = sides.map(Seam::seam).zip(ends).toMap(),
            contacts = sides.map { ending.edge to it.wall }.zip(ends).toMap(),
            links = sides.map(Seam::next).zip(borders.map { listOf(it) }).toMap(),
            blendEnds = mapOf(ending.edge to listOf(cap)),
            corners = listOf(Face(surface, forward, listOf(loop), corner)),
        )
    }
}

private fun Corners.isTightEdge(edge: Edge): Boolean =
    edge.startVertex.position.distanceTo(edge.curve.point(edge.start)) <= tolerance.linear &&
        edge.endVertex.position.distanceTo(edge.curve.point(edge.end)) <= tolerance.linear

private fun Corners.seamHit(ending: Ending, wall: Face, seam: Edge, at: Vec3): Vec3? = when (val c = seam.curve) {
    is Circle -> outcomeOf { crossingNear(ending.contactOn(wall), Plane(c.frame), at, ending.size, tolerance) }.orNull()
    is Ellipse -> outcomeOf { crossingNear(ending.contactOn(wall), Plane(c.frame), at, ending.size, tolerance) }.orNull()
    else -> outcomeOf { meetingNear(ending.contactOn(wall), c, at, fit) }.orNull()
}

private fun translationalCap(vertex: Vertex, borders: List<Edge>, tolerance: Tolerance): BSplineSurface {
    val at = vertex.position
    val splines = borders.map { border -> borderSpline(border, vertex, tolerance) }
    val (uCurve, vCurve) = splines.first() to splines.last()
    val net = uCurve.points.map { p -> vCurve.points.map { q -> p + q - at } }
    return BSplineSurface(uCurve.degree, vCurve.degree, uCurve.knots, vCurve.knots, net)
}

private fun borderSpline(border: Edge, vertex: Vertex, tolerance: Tolerance): BSplineCurve {
    val forward = border.startVertex === vertex
    val other = if (forward) border.endVertex.position else border.startVertex.position
    if (border.curve is Line) {
        return BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(vertex.position, other))
    }
    val span = border.end - border.start
    val param = { t: Double -> if (forward) border.start + t * span else border.end - t * span }
    val sign = if (forward) span else -span
    return hermiteThrough(
        { t -> border.curve.point(param(t)) },
        { t -> border.curve.derivative(param(t)) * sign },
        0.0,
        1.0,
        tolerance.linear,
    )
}

private fun Corners.pairedCap(vertex: Vertex, ending: Ending, sides: List<Seam>): Joint? {
    fun lead(edge: Edge) = if (edge.startVertex === vertex) edge.curve.derivative(edge.start) else -edge.curve.derivative(edge.end)
    val cross = lead(sides.first().seam) cross lead(sides.last().seam)
    val rate = cross dot lead(ending.edge).normalized()
    if (abs(rate) <= tolerance.angular) return null
    val at = vertex.position
    val plane = Plane(Frame.fromZ(at, if (rate > 0) cross else -cross))
    val ends = sides.mapNotNull { (wall, seam) ->
        val hit = crossingNear(ending.contactOn(wall), plane, at, ending.size, tolerance)
        Vertex(hit).takeIf { seam.distanceTo(hit) <= fit.linear && hit.distanceTo(at) > fit.linear }
    }
    if (ends.size != sides.size) return null
    val corner = cornerName(listOf(ending.first, ending.second) + sides.map(Seam::next))
    val cap = seamSection(ending, plane, ends.first(), ends.last())
    return if (reachesContacts(ending, cap)) {
        val borders = sides.zip(ends) { side, end -> along(side.seam.curve, vertex, end, at) }
        val forward = ((cap.midpoint - at) dot (ending.first.normalAt(at) + ending.second.normalAt(at))) < 0.0
        val loop = closedLoop(borders + cap, plane, forward)
        Joint(
            ends = sides.map(Seam::seam).zip(ends).toMap(),
            contacts = sides.map { ending.edge to it.wall }.zip(ends).toMap(),
            links = sides.map(Seam::next).zip(borders.map { listOf(it) }).toMap(),
            blendEnds = mapOf(ending.edge to listOf(cap)),
            corners = listOf(Face(plane, forward, listOf(loop), corner)),
        )
    } else {
        sides.singleOrNull { it.wall.surface is BSplineSurface }?.let { (wall, seam, next) ->
            stoppedOnRuling(ending, vertex, TangentJoin(wall, next, seam, seam.curve as Line, plane), corner)
        }
    }
}
