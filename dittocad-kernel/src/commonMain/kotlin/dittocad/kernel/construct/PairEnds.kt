package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.wrapped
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
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

internal fun openMitre(
    body: Body,
    picked: FaceName,
    distance: Double,
    tolerance: Tolerance,
    beside: (Face) -> Set<Face> = body::facesBeside,
): Body? {
    if (distance <= 0) return null
    val lip = body.faceCalled(picked)?.takeIf { it.surface is Cylinder } ?: return null
    val wall = slotWall(beside(lip), tolerance) ?: return null
    val seam = seamOfSlot(body, wall) ?: return null
    val fit = tolerance.over(body)
    val round = Rounds.roundOf(body, picked, fit)?.takeIf { it.arc.convex && it.radiusMovedBy(distance) <= tolerance.linear }
        ?: return null
    val result = outcomeOf { MitredSlot(body, seam, round.radius, fit, beside).opened(wall, round.chain + picked) }
    return result.orNull()?.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
}

private fun seamOfSlot(body: Body, wall: Face): Edge? {
    val seam = wall.edges.singleOrNull { e -> body.facesOn(e).any { it !== wall && it.surface is Plane } }
    return seam?.takeIf { it.curve is Line && it.startVertex !== it.endVertex }
}

private fun slotWall(around: Set<Face>, fit: Tolerance): Face? {
    if (around.none { it.surface is BSplineSurface || it.surface is Pipe }) return null
    val planes = around.filter { it.surface is Plane }
    val axis = around.mapNotNull { (it.surface as? Torus)?.frame?.z }.singleOrNull()
    return planes.singleOrNull { axis == null || abs((it.surface as Plane).frame.z dot axis) <= fit.angular }
}

private fun Edge.at(v: Vertex) = startVertex === v || endVertex === v

private fun Edge.ends() = listOf(startVertex, endVertex)

private fun lineOfSlot(a: Vertex, b: Vertex): Edge {
    val span = b.position - a.position
    return Edge(Line(a.position, span.normalized()), 0.0, span.length, a, b)
}

private class MitredSlot(val body: Body, val seam: Edge, val radius: Double, val fit: Tolerance, val beside: (Face) -> Set<Face>) {
    private val up = (seam.endVertex.position - seam.startVertex.position).normalized()
    private val ends = seam.ends()
    private val edit = SlotEdges(body)

    private fun demand(valid: Boolean) {
        if (!valid) fail(FailureKind.INVALID_INPUT, "the round does not follow both sides of the slot", listOf(seam.midpoint))
    }

    private fun <T> T?.needed(): T = this ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "the slot has no common mitre", listOf(seam.midpoint))

    private fun shared(a: Face, b: Face) = a.edges.singleOrNull { b in body.facesOn(it) }.needed()

    private fun across(face: Face, edge: Edge) = body.facesOn(edge).singleOrNull { it !== face }.needed()

    private fun parallel(frame: Frame) = (frame.z cross up).length <= fit.angular

    private fun aligned(frame: Frame, centre: Vec3) = parallel(frame) && ((frame.origin - centre) cross up).length <= fit.linear

    private fun strip(wall: Face): List<Face> {
        val rim = wall.loops.singleOrNull().needed().coedges
        val joint = rim.singleOrNull { it.edge === seam }.needed()
        val path = rim.dropWhile { it !== joint }.drop(1) + rim.takeWhile { it !== joint }
        val ordered = if (joint.forward) path.reversed() else path
        return ordered.map { across(wall, it.edge) }.also { demand(it.size > 1) }
    }

    private fun throats(a: List<Face>, b: List<Face>) = ends.indices.map { i ->
        val x = a.atEnd(i)
        val y = b.atEnd(i)
        val cut = shared(x, y)
        demand(cut.at(ends[i]))
        val common = beside(x).intersect(beside(y))
        common.singleOrNull { it.surface is Torus || it.surface is Cylinder }.needed()
    }

    private fun List<Face>.atEnd(i: Int) = if (i == 0) first() else last()

    fun opened(wall: Face, asked: Set<FaceName>): Body {
        val other = across(wall, seam)
        demand((wall.normalAt(seam.midpoint) dot other.normalAt(seam.midpoint)) < 0.0)
        val a = strip(wall)
        val b = strip(other)
        val removed = (a + b).toSet()
        demand(a.size == b.size && removed.size == a.size + b.size)
        demand(removed.all { it.loops.size == 1 })
        demand(removed.map { it.name }.containsAll(asked))
        val inside = throats(a, b)
        val avoid = removed + inside + wall + other
        val left = Flank(wall, a, avoid)
        val right = Flank(other, b, avoid)
        val centre = (shared(left.backing.first(), inside.first()).curve as? Circle).needed().frame.origin
        left.check(centre)
        right.check(centre)
        demand(left.backing.intersect(right.backing.toSet()).isEmpty())
        val tips = inside.mapIndexed { i, face -> point(face, left, right, i) }
        demand(((tips.first().position - ends.first().position) dot up) < 0)
        demand(((tips.last().position - ends.last().position) dot up) > 0)
        val upright = lineOfSlot(tips.first(), tips.last())
        edit.replace(wall, other, seam, upright)
        edit.remove(removed)
        left.build(tips)
        right.build(tips)
        return edit.done(removed)
    }

    private fun point(inner: Face, a: Flank, b: Flank, i: Int): Vertex {
        val x = a.backing.atEnd(i)
        val y = b.backing.atEnd(i)
        val ring = (shared(x, inner).curve as? Circle).needed()
        val mate = (shared(y, inner).curve as? Circle).needed()
        val centre = ring.frame.origin
        val core = when (val surface = inner.surface) {
            is Torus -> surface.frame
            is Cylinder -> surface.frame
            else -> null
        }
        demand(aligned(core.needed(), centre) && parallel(ring.frame) && parallel(mate.frame))
        demand(abs(ring.radius - mate.radius) <= fit.linear && centre.distanceTo(mate.frame.origin) <= fit.linear)
        val p = seam.midpoint - centre
        val radial = p - up * (p dot up)
        demand(radial.length > ring.radius && (radial dot a.normal) > fit.linear)
        demand(abs(radial dot (a.normal - b.normal)) <= fit.linear)
        val base = Vertex(centre + radial.normalized() * ring.radius)
        val tip = Vertex(centre + radial + up * lift(x, centre, radial.length - ring.radius))
        demand(abs(y.surface.signedDistance(tip.position)) <= fit.linear)
        demand((x.normalAt(base.position) - y.normalAt(base.position)).length <= fit.angular)
        val first = a.extension(i, inner, base)
        val last = b.extension(i, inner, base)
        val cut = shared(a.band.atEnd(i), inner)
        val far = shared(b.band.atEnd(i), inner)
        edit.patch(inner, a.band.atEnd(i), cut, listOf(first, far, last))
        edit.add(x, y, lineOfSlot(base, tip))
        return tip
    }

    private fun lift(face: Face, centre: Vec3, distance: Double) = when (val s = face.surface) {
        is Plane -> 0.0.also { demand(parallel(s.frame)) }
        is Cone -> {
            demand(aligned(s.frame, centre) && abs(s.slope) > fit.angular)
            distance / (s.slope * (s.frame.z dot up))
        }
        else -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a slot end is neither flat nor conical", faces = listOf(face.name))
    }

    private inner class Flank(val face: Face, val band: List<Face>, skip: Set<Face>) {
        val normal = face.normalAt(seam.midpoint)
        val backing = band.map { patch -> beside(patch).singleOrNull { it !in skip }.needed() }

        init {
            demand(abs(normal dot up) <= fit.angular && backing.toSet().size == band.size)
            demand(band.all { valid(it) })
            band.zipWithNext().forEachIndexed { index, (a, b) -> section(shared(a, b), index) }
        }

        fun check(centre: Vec3) {
            backing.forEach { support ->
                val valid = when (val surface = support.surface) {
                    is Plane -> parallel(surface.frame)
                    is Cylinder -> aligned(surface.frame, centre)
                    is Cone -> aligned(surface.frame, centre)
                    is Torus -> aligned(surface.frame, centre) && surface.major > surface.minor
                    else -> false
                }
                demand(valid)
            }
        }

        private fun valid(patch: Face): Boolean = when (val s = patch.surface) {
            is Cylinder -> patch.forward && abs(s.radius - radius) <= fit.linear
            is Pipe -> patch.forward && !s.varies && abs(s.radius - radius) <= fit.linear
            is BSplineSurface -> s.onSlotWall(face.surface as Plane, radius, fit)
            else -> false
        }

        private fun section(edge: Edge, index: Int) {
            val arc = (edge.curve as? Circle).needed()
            demand(abs(arc.radius - radius) <= fit.linear)
            val centre = arc.frame.origin
            val rim = edge.ends().singleOrNull { it.position.distanceTo(centre + normal * radius) <= fit.linear }.needed()
            val outer = edge.ends().single { it !== rim }.position
            val supports = listOf(backing[index], backing[index + 1])
            demand(supports.all { outer.distanceTo(centre + it.normalAt(outer) * radius) <= fit.linear })
            demand(supports.all { abs(it.surface.signedDistance(outer)) <= fit.linear })
        }

        fun extension(index: Int, inner: Face, base: Vertex): Edge {
            val support = backing.atEnd(index)
            val arc = shared(support, inner)
            val stop = shared(band.atEnd(index), inner)
            val old = stop.ends().singleOrNull { arc.at(it) }.needed()
            val curve = (arc.curve as? Circle).needed()
            val a = curve.parameter(old.position)
            val b = wrapped(curve.parameter(base.position), a - PI, 2 * PI)
            demand(if (old === arc.startVertex) b < a else a < b)
            demand(abs(b - a) + arc.end - arc.start < 2 * PI)
            val edge = if (a < b) Edge(curve, a, b, old, base) else Edge(curve, b, a, base, old)
            demand(edge.endGap <= fit.linear)
            edit.add(support, edge)
            return edge
        }

        private fun wallPoint(centre: Vec3, r: Double): Vec3 {
            val v = seam.midpoint - centre
            val shift = v dot normal
            demand(r > abs(shift))
            val axis = normal cross up
            val along = if ((axis dot v) > 0) axis else -axis
            return centre + normal * shift + along * sqrt(r * r - shift * shift)
        }

        private fun corner(a: Face, b: Face): Vertex {
            val old = shared(a, b)
            val arc = (old.curve as? Circle).needed()
            demand(parallel(arc.frame))
            val end = old.ends().singleOrNull { edit.vanished(it) }.needed()
            val point = Vertex(wallPoint(arc.frame.origin, arc.radius))
            val start = end === old.startVertex
            val t = if (start) old.start else old.end
            val u = wrapped(arc.parameter(point.position), t - PI, 2 * PI)
            demand(if (start) u < old.start else u > old.end)
            val trim = if (start) Edge(arc, u, old.end, point, old.endVertex) else Edge(arc, old.start, u, old.startVertex, point)
            demand(trim.end - trim.start < 2 * PI && trim.endGap <= fit.linear)
            edit.replace(a, b, old, trim)
            return point
        }

        private fun edgeBetween(support: Face, a: Vertex, b: Vertex): Edge {
            val surface = support.surface
            if (surface is Plane || surface is Cylinder) {
                val line = lineOfSlot(a, b)
                demand(abs(surface.signedDistance(line.midpoint)) <= fit.linear)
                return line
            }
            val frame = when (surface) {
                is Torus -> surface.frame
                is Cone -> surface.frame
                else -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "the outside of the slot is not turned", faces = listOf(support.name))
            }
            val o = frame.origin
            fun profile(p: Vec3): Vec2 {
                val h = (p - o) dot up
                return Vec2((p - o - up * h).length, h)
            }
            val first = profile(a.position)
            val last = profile(b.position)
            if (surface is Torus) {
                val centre = Vec2(surface.major, 0.0)
                demand(((first - centre) + (last - centre)).length > fit.linear)
                demand(surface.major - surface.minor > abs((seam.midpoint - o) dot normal))
            }
            // Lift the meridian into the flank plane on the same radial branch as the slot tip.
            val path = Meeting(surface, face.surface).trace(0.0..1.0, false) { t ->
                val chord = first + (last - first) * t
                val uv = if (surface is Torus) {
                    val centre = Vec2(surface.major, 0.0)
                    centre + (chord - centre) * (surface.minor / (chord - centre).length)
                } else {
                    chord
                }
                wallPoint(o + up * uv.y, uv.x)
            }
            val curve = IntersectionCurve(surface, face.surface, path)
            return Edge(curve, curve.knots.first(), curve.knots.last(), a, b)
        }

        fun build(tips: List<Vertex>) {
            val points = listOf(tips.first()) + backing.zipWithNext(::corner) + tips.last()
            points.zipWithNext().forEachIndexed { i, (a, b) ->
                val support = backing[i]
                val edge = edgeBetween(support, a, b)
                demand(edge.endGap <= fit.linear)
                edit.add(face, support, edge)
            }
        }
    }
}

internal fun BSplineSurface.onSlotWall(wall: Plane, radius: Double, fit: Tolerance): Boolean {
    fun on(p: Vec3) = abs(wall.signedDistance(p)) <= fit.linear
    val borders = listOf(net.first(), net.last(), net.map { it.first() }, net.map { it.last() })
    return borders.any { row -> row.all(::on) } &&
        net.all { row -> row.all { abs(wall.signedDistance(it)) <= 2 * radius + fit.linear } }
}

private class SlotEdges(val body: Body) {
    private val fresh = mutableListOf<Face>()
    private val gone = mutableSetOf<Edge>()
    private val corners = mutableSetOf<Vertex>()
    private val extra = mutableMapOf<Face, MutableList<Edge>>()
    private val directions = mutableMapOf<Face, MutableMap<Edge, Boolean>>()

    private fun missed(): Nothing = fail(FailureKind.OPEN_BOUNDARY, "the edges round the slot do not meet")

    fun remove(band: Set<Face>) {
        val edges = band.flatMap { it.edges }
        gone += edges
        corners += edges.flatMap { it.ends() }
    }

    fun vanished(v: Vertex) = v in corners

    fun add(face: Face, e: Edge) {
        extra.getOrPut(face) { mutableListOf() } += e
    }

    fun add(a: Face, b: Face, e: Edge) {
        add(a, e)
        add(b, e)
    }

    private fun use(face: Face, old: Edge) = face.loops.flatMap { it.coedges }.singleOrNull { it.edge === old } ?: missed()

    fun replace(a: Face, b: Face, old: Edge, e: Edge) {
        gone += old
        listOf(a, b).forEach { face ->
            directions.getOrPut(face) { mutableMapOf() }[e] = use(face, old).forward
        }
    }

    private fun loop(start: Coedge, left: MutableSet<Edge>, byEnd: Map<Vertex, List<Edge>>): Loop {
        val path = mutableListOf(start)
        while (path.last().endVertex !== start.startVertex) {
            val end = path.last().endVertex
            val next = byEnd[end]?.singleOrNull { it in left } ?: missed()
            left.remove(next)
            path += Coedge(next, next.startVertex === end)
        }
        return Loop(path)
    }

    // The part uncovered at a mitre shares the bore's surface and the old trim. The rest of the bore stays as it is.
    fun patch(inner: Face, side: Face, old: Edge, edges: List<Edge>) {
        val name = FaceName("${inner.name.value}.extension.${side.name.value}")
        if (body.faceCalled(name) != null) missed()
        val left = edges.toMutableSet()
        val rim = loop(use(side, old), left, endsOf(left))
        if (left.isNotEmpty()) missed()
        fresh += Face(inner.surface, inner.forward, listOf(rim), name, inner.origins)
    }

    private fun endsOf(edges: Set<Edge>) = edges.flatMap { e -> e.ends().map { it to e } }.groupBy({ it.first }, { it.second })

    private fun changed(face: Face, edges: List<Edge>): Face {
        val rim = face.loops.singleOrNull { ring -> ring.coedges.any { it.edge in gone } } ?: missed()
        val known = rim.coedges.filterNot { it.edge in gone }.associate { it.edge to it.forward }
        val seeds = known + directions[face].orEmpty()
        val left = (seeds.keys + edges).toMutableSet()
        val byEnd = endsOf(left)
        val start = seeds.keys.firstOrNull() ?: missed()
        left.remove(start)
        val made = loop(Coedge(start, seeds.getValue(start)), left, byEnd)
        if (left.isNotEmpty() || made.coedges.any { seeds[it.edge]?.let { dir -> dir != it.forward } == true }) missed()
        return face.withLoops(face.loops.map { if (it === rim) made else it })
    }

    fun done(removed: Set<Face>): Body {
        val replaced = extra.mapValues { (face, edges) -> listOf(changed(face, edges)) }
        return carriedBody(body, replaced + removed.associateWith { emptyList<Face>() }, fresh)
    }
}
