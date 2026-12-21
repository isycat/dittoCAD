package dittocad.kernel.construct

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

// Only the wall left between the round and the opposite cap can cross a branch of the slot.
class RefilledSlot private constructor(private val section: SlotSection, private val moved: Body) {
    companion object {
        fun of(before: Body, after: Body, wall: Face, tolerance: Tolerance, users: (Edge) -> List<Face> = before::facesOn): RefilledSlot? {
            if (after.faceNamed(wall.name) != null || !wall.startsSlot()) return null
            val section = outcomeOf { SlotSection(before, wall, tolerance.over(before), users).closedBy(after) }.orNull()
            return section?.let { RefilledSlot(it, after) }
        }

        internal fun moved(before: Body, wall: Face, by: Vec3, fit: Tolerance): Body? {
            if (!wall.startsSlot()) return null
            val section = outcomeOf { SlotSection(before, wall, fit.over(before), before::facesOn) }.orNull() ?: return null
            return if (section.reached(by)) section.filled() else null
        }
    }

    fun supports(body: Body, wall: FaceName) = body === moved && section.seat(wall) != null

    fun rounded(body: Body, wall: FaceName, radius: Double, name: String): Body? {
        if (body !== moved) return null
        val edge = section.seat(wall) ?: return null
        val made = Blends.fillet(section.source, listOf(edge), radius, name, section.fit).orNull()
        return made?.let { outcomeOf { section.rolled(it, wall, radius) }.orNull()?.filled() }
    }
}

private fun Edge.atCrown() = curve is Ellipse || curve is Circle

private fun Face.atCrown() = surface is Plane && loops.size == 1 && edges.any { it.atCrown() }

private fun Face.startsSlot() = atCrown() && edges.any { it.curve is Line } &&
    edges.singleOrNull { it.curve !is Line }?.isClosed == false

private fun Edge.at(v: Vertex) = startVertex === v || endVertex === v

private fun Edge.other(v: Vertex) = if (v === startVertex) endVertex else startVertex

private class SlotSection(val source: Body, val near: Face, val fit: Tolerance, val users: (Edge) -> List<Face>) {
    private val origin = near.edges.first().midpoint
    private val axis = near.normalAt(origin)

    private fun mismatched(): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "the mouth and the end of the slot do not span the same walls",
        at = listOf(origin),
        faces = listOf(near.name),
    )

    private fun <T> T?.needed(): T = this ?: mismatched()

    private fun demand(holds: Boolean) {
        if (!holds) mismatched()
    }

    private fun around(face: Face) = face.edges.flatMap(users).toSet() - face

    private fun shared(a: Face, b: Face) = a.edges.singleOrNull { b in users(it) }.needed()

    private fun use(edge: Edge) = near.loops.singleOrNull().needed().coedges.singleOrNull { it.edge === edge }.needed()

    private fun opposite(face: Face): Boolean {
        if (face.surface !is Plane || (face.normalAt(origin) + axis).length > fit.angular) return false
        return ((face.edges.first().midpoint - origin) dot axis) > fit.linear
    }

    private val walls = around(near)
    private val end = walls.singleOrNull { it.atCrown() && around(it).singleOrNull(::opposite) != null }.needed()
    private val far = around(end).singleOrNull(::opposite).needed()
    private val travel = axis * ((far.edges.first().midpoint - origin) dot axis)
    private val along = end.normalAt(origin)
    private val others = around(far)
    private val common = walls.intersect(others) - end
    private val crown = common.singleOrNull { it.surface is BSplineSurface || it.surface is Sphere }
    private val round = walls.singleOrNull { it.surface is Cylinder }
    private val top = round ?: common.singleOrNull { it.surface is Plane }.needed()

    private fun shoulder(sides: Set<Face>) =
        sides.singleOrNull { it !== end && it.surface is Plane && (it.normalAt(origin) - along).length <= fit.angular }.needed()

    private val arm: Face = shoulder(walls)
    private val mate: Face = shoulder(others)
    private val a: Face = (walls - listOfNotNull(arm, end, crown, top)).singleOrNull().needed()
    private val b: Face = if (crown == null) a else (others - common - mate - end).singleOrNull().needed()
    private val left: Edge = shared(near, arm)
    private val right: Edge = shared(far, mate)
    private val up = shared(near, top)
    private val rim = shared(near, end)
    private val root = shared(far, end)
    private val first: Vertex = left.joint(shared(near, a))
    private val last: Vertex = right.joint(shared(far, b))
    private val p = left.joint(up)
    private val q = right.other(last)

    private fun Edge.joint(edge: Edge) = listOf(startVertex, endVertex).singleOrNull { edge.at(it) }.needed()

    private fun aligns(from: Vertex, to: Vertex) = (from.position + travel).distanceTo(to.position) <= fit.linear

    private fun clear() {
        val known = walls + others + near + far
        val box = near.holding.union(far.holding)
        demand(source.facesMeeting(box, fit.linear).all { it in known || it.clears(box.grown(fit.linear).intersection(it.holding)) })
    }

    // A plane clear of the overlap's enclosing ball at every rim can only meet it if it covers the projected centre.
    private fun Face.clears(overlap: Aabb): Boolean {
        val shape = surface
        if (round != null && shape is Plane && clearsBeyondRound(shape, overlap)) return true
        val centre = overlap.center
        val radius = overlap.size.length / 2.0 + fit.linear
        return when {
            !isAnalyticBound(shape) -> false
            abs(shape.signedDistance(centre)) > radius -> true
            shape is Plane -> clearsPlaneBall(shape, centre, radius)
            else -> false
        }
    }

    private fun clearsBeyondRound(shape: Plane, overlap: Aabb): Boolean {
        val side = axis cross along
        val depth = if (((p.position - first.position) dot side) > 0.0) side.normalized() else -side.normalized()
        val normal = if ((shape.frame.z dot depth) < 0.0) -shape.frame.z else shape.frame.z
        val across = normal - depth * (normal dot depth)
        val limit = (p.position dot depth) * (normal dot depth) + overlap.corners.maxOf { it dot across }
        return (shape.frame.origin dot normal) > limit + fit.linear
    }

    private fun isAnalyticBound(shape: Surface): Boolean = when (shape) {
        is Plane, is Cone, is Cylinder, is Sphere -> true
        else -> false
    }

    private fun Face.clearsPlaneBall(shape: Plane, centre: Vec3, radius: Double): Boolean {
        val point = shape.point(shape.parameters(centre))
        return locate(point, fit) == Containment.OUTSIDE && edgeTree.holding(centre, radius).all { index ->
            val edge = edges[index]
            (edge.curve is Line || edge.curve is Circle) && edge.distanceTo(centre) > radius
        }
    }

    init {
        demand(near.loops.size == 1 && far.loops.size == 1 && end.loops.size == 1)
        demand(a.surface is Plane && b.surface is Plane && abs(axis dot along) <= fit.angular)
        demand(listOf(left, right, up, rim, root).all { it.curve is Line })
        demand(aligns(first, last) && (round != null || aligns(p, q)))
        demand(((p.position - up.joint(rim).position) dot along) > fit.linear)
        demand((a.normalAt(first.position) - b.normalAt(last.position)).length <= fit.angular)
        val normal = a.normalAt(first.position)
        demand(abs(normal dot axis) <= fit.angular && abs(normal dot along) <= fit.angular)
        demand(abs((last.position - first.position) dot along) <= fit.linear)
        if (round == null) {
            demand(top.surface is Plane && crown != null)
            demand((a.normalAt(first.position) - top.normalAt(p.position)).length <= fit.angular)
        }
    }

    fun reached(by: Vec3) = round == null && (axis dot by) >= travel.length - fit.linear && (axis cross by).length <= fit.linear

    fun seat(wall: FaceName) = when (wall) {
        top.name -> up
        a.name -> shared(near, a)
        else -> null
    }

    fun closedBy(after: Body): SlotSection {
        demand(round == null && after.faceNamed(far.name) == null && after.faceNamed(end.name) == null)
        clear()
        val join = after.facesOn(left).singleOrNull { it !== arm }.needed()
        demand(join.surface === arm.surface && join in after.facesOn(right))
        demand(after.faceNamed(arm.name) === arm && after.faceNamed(mate.name) === mate)
        return this
    }

    fun rolled(made: Body, wall: FaceName, radius: Double): SlotSection {
        val kept = made.faceNamed(near.name).needed()
        val slot = SlotSection(made, kept, fit, made::facesOn)
        val roll = slot.round.needed()
        val cylinder = (roll.surface as? Cylinder).needed()
        demand(abs(cylinder.radius - radius) <= fit.linear && (cylinder.frame.z cross along).length <= fit.angular)
        demand(slot.far.name == far.name && slot.end.name == end.name)
        demand(slot.arm.name == arm.name)
        demand(slot.mate.name == mate.name || (slot.mate === slot.arm && made.faceNamed(mate.name) === slot.arm))
        demand(slot.a.name == (if (wall == top.name) a else top).name)
        val offset = slot.up.midpoint - cylinder.frame.origin
        demand(abs((offset cross cylinder.frame.z).length - radius) <= fit.linear)
        demand((roll.normalAt(slot.up.midpoint) dot axis) > 0.0)
        return slot
    }

    private fun line(from: Vertex, to: Vertex): Edge {
        val delta = to.position - from.position
        demand(delta.length > fit.linear)
        return Edge(Line(from.position, delta.normalized()), 0.0, delta.length, from, to)
    }

    private fun Vertex.inside(edge: Edge): Vertex {
        val along = edge.endVertex.position - edge.startVertex.position
        val at = position - edge.startVertex.position
        val distance = at dot along.normalized()
        demand(distance > fit.linear && distance < along.length - fit.linear)
        demand((at cross along.normalized()).length <= fit.linear)
        return this
    }

    private fun loop(path: List<Coedge>, extra: List<Edge>): Loop {
        val uses = path.toMutableList()
        val open = extra.toMutableSet()
        while (open.isNotEmpty()) {
            val vertex = uses.last().endVertex
            val next = open.singleOrNull { it.at(vertex) }.needed()
            open.remove(next)
            uses += Coedge(next, next.startVertex === vertex)
        }
        demand(uses.last().endVertex === uses.first().startVertex)
        return Loop(uses)
    }

    private fun strip(face: Face, seed: Edge, vararg edges: Edge): Face {
        val name = FaceName("${face.name}~${near.name}")
        demand(source.faceNamed(name) == null)
        return Face(face.surface, face.forward, listOf(loop(listOf(use(seed)), edges.toList())), name, face.origins)
    }

    private fun trim(face: Face, used: Set<Edge>, vararg edges: Edge): List<Face> {
        val ring = face.loops.singleOrNull().needed().coedges
        val first = ring.indexOfFirst { it.edge in used }
        demand(first >= 0)
        val keep = (ring.drop(first) + ring.take(first)).filterNot { it.edge in used }
        demand(keep.isNotEmpty() && keep.size + used.size == ring.size)
        demand(keep.zipWithNext().all { (x, y) -> x.endVertex === y.startVertex })
        return listOf(face.withLoops(listOf(loop(keep, edges.toList()))))
    }

    private fun circleAcross(skin: Face, start: Vertex, finish: Vertex): Edge {
        val curve = (shared(a, skin).curve as? Circle).needed()
        demand(curve.coincidesWith(shared(b, skin).curve, fit))
        demand(slotCircle(skin, curve, fit))
        val centre = curve.frame.origin
        demand(((centre - first.position) dot along) > fit.linear)
        demand(((centre - rim.midpoint) dot along) > curve.radius + fit.linear)
        demand(listOf(first, last).all { it.position.distanceTo(centre) < curve.radius - fit.linear })
        val u = curve.parameter(start.position)
        val v = wrapped(curve.parameter(finish.position), u - PI, 2 * PI)
        demand(abs(u - v) > fit.angular)
        return if (u < v) Edge(curve, u, v, start, finish) else Edge(curve, v, u, finish, start)
    }

    private fun extend(skin: Face, bar: Edge): List<Face> {
        val x = shared(near, skin)
        val y = shared(far, skin)
        val one = shared(near, a)
        val two = shared(far, b)
        val arc = circleAcross(skin, x.joint(one), y.joint(two))
        return listOf(strip(skin, x, shared(end, skin), y, arc), strip(a, one, bar, two, arc))
    }

    private fun shut(bottom: Edge, cap: List<Face>): Body {
        val rail = line(p, q)
        val mouth = strip(arm, left, rail, right, bottom)
        val taken = setOf(up, shared(far, top), shared(end, top))
        val changes = mapOf(near to emptyList(), far to emptyList(), end to emptyList(), top to trim(top, taken, rail))
        return carriedBody(source, changes, cap + mouth)
    }

    private fun ledge(span: Edge, finish: Edge, rail: Edge): Face {
        val name = FaceName("${near.name}~lip")
        demand(source.faceNamed(name) == null)
        val normal = (p.position - first.position).normalized()
        val plane = Plane(Frame.fromZ(p.position, normal))
        return Face(plane, true, listOf(loop(listOf(use(up)), listOf(span, finish, rail))), name)
    }

    private fun remaining(outer: Edge, rail: Edge, cut: Edge, closed: Face): List<Face> {
        val keep = shared(far, closed)
        val taken = if (crown == null) {
            setOf(root, right, keep)
        } else {
            demand(round === top && shared(far, top) !== keep)
            setOf(root, right, keep, shared(far, b))
        }
        return trim(far, taken, rail, cut, outer)
    }

    private fun partial(bottom: Edge, cap: List<Face>): Body {
        val closed = crown ?: a
        val u = rim.joint(up)
        val v = root.other(root.joint(shared(far, closed)))
        val pt = Vertex(p.position + travel).inside(right)
        val ut = Vertex(u.position + travel).inside(root)
        val span = line(p, pt)
        val finish = line(u, ut)
        val rail = line(pt, ut)
        val outer = line(pt, q)
        val cut = line(v, ut)
        val lower = line(last, pt)
        val mouth = strip(arm, left, span, lower, bottom)
        val changes = mapOf(
            near to emptyList(),
            mate to trim(mate, setOf(right), lower, outer),
            end to trim(end, setOf(rim, root, shared(end, closed)), finish, cut),
            far to remaining(outer, rail, cut, closed),
        )
        val floor = if (crown == null) {
            val taken = setOf(shared(near, a), shared(far, a), shared(end, a))
            mapOf(a to trim(a, taken, bottom))
        } else {
            emptyMap()
        }
        return carriedBody(source, changes + floor, cap + mouth + ledge(span, finish, rail))
    }

    fun filled(): Body? {
        val made = outcomeOf {
            clear()
            val bottom = line(first, last)
            val cap = crown?.let { extend(it, bottom) }.orEmpty()
            if (round == null) shut(bottom, cap) else partial(bottom, cap)
        }
        return made.orNull()?.takeIf { BodyCheck.soundSince(it, listOf(source), fit) }
    }
}

private fun slotCircle(face: Face, arc: Circle, fit: Tolerance): Boolean = when (val surface = face.surface) {
    is Sphere -> {
        val offset = surface.frame.origin - arc.frame.origin
        val radius = sqrt(offset.length * offset.length + arc.radius * arc.radius)
        (offset cross arc.frame.z).length <= fit.linear && abs(radius - surface.radius) <= fit.linear
    }
    is BSplineSurface -> CrownCircle(arc, fit).bounds(surface)
    else -> false
}

private class CrownCircle(val arc: Circle, val fit: Tolerance) {
    private val centre = arc.frame.origin
    private val axis = arc.frame.z

    private fun onCircle(point: Vec3) = abs(point.length - arc.radius) <= fit.linear && abs(point dot axis) <= fit.linear

    // A circular quadratic has its middle control at the intersection of its tangents.
    private fun turn(span: List<Vec3>, weights: List<Double>): Double {
        val (a, b, c) = span.map { it - centre }
        if (!onCircle(a) || !onCircle(c)) return 0.0
        val chord = (a + c) / 2.0
        val cosine = chord.length / arc.radius
        if (cosine <= fit.angular) return 0.0
        val deviation = chord.distanceTo(b * (cosine * cosine))
        val weight = weights[1] / sqrt(weights.first() * weights.last())
        return if (deviation <= fit.linear && abs(weight - cosine) * arc.radius <= fit.linear) (a cross c) dot axis else 0.0
    }

    private fun traces(points: List<Vec3>, weights: List<Double>, degree: Int): Boolean {
        if (points.first().distanceTo(points.last()) > fit.linear) return false
        val span = degree + 1
        val turns = points.windowed(span, degree).zip(weights.windowed(span, degree)).map { (p, w) -> turn(p, w) }
        return turns.all { it > 0.0 } || turns.all { it < 0.0 }
    }

    private fun clamped(knots: List<Double>, degree: Int) =
        knots[degree] == knots.first() && knots[knots.lastIndex - degree] == knots.last()

    private fun quadratic(knots: List<Double>, degree: Int): Boolean {
        if (degree != 2) return false
        val interior = knots.drop(degree + 1).dropLast(degree + 1)
        return interior.groupingBy { it }.eachCount().values.all { it == degree }
    }

    fun bounds(surface: BSplineSurface): Boolean {
        val weights = surface.weights ?: return false
        if (!clamped(surface.knotsU, surface.degreeU) || !clamped(surface.knotsV, surface.degreeV)) return false
        val net = surface.net
        if (quadratic(surface.knotsV, surface.degreeV)) {
            if (listOf(0, net.lastIndex).any { row -> traces(net[row], weights[row], surface.degreeV) }) return true
        }
        if (!quadratic(surface.knotsU, surface.degreeU)) return false
        return listOf(0, net.first().lastIndex).any { column ->
            traces(net.map { it[column] }, weights.map { it[column] }, surface.degreeU)
        }
    }
}
