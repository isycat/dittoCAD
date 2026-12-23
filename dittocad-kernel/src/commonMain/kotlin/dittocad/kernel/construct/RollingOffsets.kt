package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.facesAwayFrom
import dittocad.kernel.geometry.followsPipe
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.liesOn
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs

internal class RollingOffsets(private val source: Body, private val fit: Tolerance) {
    fun recover(outside: Body, candidates: List<Face>): Body {
        val remaining = candidates.toMutableSet()
        val edits = mutableMapOf<Face, List<Face>>()
        val changes = mutableMapOf<Edge, Edge>()
        val patches = mutableMapOf<Face, Surface>()
        val vertices = mutableMapOf<Vertex, Vertex>()
        for (face in candidates) {
            if (!remaining.remove(face)) continue
            val region = component(face, remaining, outside)
            val damaged = region.any { needsRepair(outside, it) }
            val band = if (damaged) outcomeOf { match(outside, region) }.orNull() else null
            if (band != null) {
                changes += band.edges
                patches += band.surfaces
                vertices += band.vertices
            }
        }
        if (changes.isEmpty()) return outside
        val affected = changes.keys.flatMapTo(patches.keys.toMutableSet(), outside::facesOn)
        for (face in affected) {
            val loops = face.loops.map { loop ->
                val uses = loop.coedges.map { use ->
                    val edge = changes[use.edge] ?: use.edge
                    val same = edge.startVertex === (vertices[use.edge.startVertex] ?: use.edge.startVertex)
                    Coedge(edge, use.forward == same)
                }
                Loop(uses)
            }
            val surface = patches[face]
            val made = if (surface == null) face.withLoops(loops) else Face(surface, surface is Pipe, loops, face.name, face.origins)
            edits[face] = listOf(made)
        }
        return carriedBody(outside, edits, emptyList())
    }

    private fun needsRepair(body: Body, face: Face) = face.edges.any { edge ->
        body.facesOn(edge).any { (it.strays[edge] ?: 0.0) > fit.linear }
    }

    private fun component(first: Face, remaining: MutableSet<Face>, outside: Body): Set<Face> {
        val queue = ArrayDeque<Face>()
        queue.add(first)
        val faces = mutableSetOf<Face>()
        while (queue.isNotEmpty()) {
            val face = queue.removeFirst()
            faces += face
            outside.facesBeside(face).filterTo(queue, remaining::remove)
        }
        return faces
    }

    private fun match(body: Body, region: Set<Face>): Band? {
        val adjacent = region.flatMapTo(mutableSetOf(), body::facesBeside) - region
        val cylinders = adjacent.filter { it.surface is Cylinder }
        val host = cylinders.maxByOrNull { (it.surface as Cylinder).radius } ?: return null
        val holes = cylinders.filter { it !== host }
        val bore = holes.firstOrNull()?.surface as? Cylinder
        return bore?.let { band(body, region, adjacent, host, it) }
    }

    private fun band(body: Body, region: Set<Face>, adjacent: Set<Face>, host: Face, bore: Cylinder): Band? {
        val holes = adjacent.filter { it !== host && it.surface is Cylinder }
        val shaft = host.surface as Cylinder
        val straight = region.filterTo(mutableSetOf()) { face -> face.edges.any { it.curve is Line } }
        if (holes.any { it.forward || !sameBore(it.surface as Cylinder, bore) }) return null
        val rings = region - straight
        val ends = adjacent.filter { it.surface is Torus }
        val crossed = abs(bore.frame.z dot shaft.frame.z) <= fit.angular
        val matched = rings.isNotEmpty() && holes.size + 1 + ends.size == adjacent.size && crossed && ends.all { it.forward }
        if (!matched) return null
        return radius(rings, ends, body)?.let { Band(body, host, bore, rings, it) }?.takeIf { align(it, straight) }
    }

    private fun align(band: Band, straight: Set<Face>): Boolean {
        val bore = band.bore
        val host = band.host
        val radius = band.radius
        val shaft = host.surface as Cylinder
        val guide = bore.copy(radius = bore.radius + radius)
        val offset = shaft.radius + if (host.forward) -radius else radius
        if (offset <= guide.radius || !straight.all { band.alignBore(it, fit) }) return false
        val track = shaft.copy(radius = offset)
        val paths = intersect(guide, track, Tolerance.DEFAULT) as? SurfaceIntersection.Curves ?: return false
        return band.rings.all { face -> fitRound(band, face, paths, guide, track) } && band.closed()
    }

    private fun fitRound(band: Band, face: Face, paths: SurfaceIntersection.Curves, guide: Cylinder, track: Cylinder): Boolean {
        val moved = face.surface as OffsetSurface
        val size = band.radius + moved.distance
        if (face.forward || moved.distance >= 0.0 || size <= fit.linear) return false
        val precision = precision(face, moved) ?: return false
        val spine = paths.curves.singleOrNull { moved.base.followsPipe(it, guide, track, size, precision, band.radius) }
        return spine != null && band.add(face, spine, precision.linear)
    }

    private fun sameBore(a: Cylinder, b: Cylinder) = abs(a.radius - b.radius) <= Tolerance.DEFAULT.linear &&
        (a.frame.z cross b.frame.z).length <= fit.angular &&
        ((a.frame.origin - b.frame.origin) cross b.frame.z).length <= Tolerance.DEFAULT.linear

    private fun precision(face: Face, moved: OffsetSurface): Tolerance? {
        val original = source.facesMeeting(face.bounds, abs(moved.distance) + fit.linear).singleOrNull { it.surface === moved.base }
            ?: return null
        val gaps = original.edges.map { edge -> source.facesOn(edge).maxOf { it.strays[edge] ?: 0.0 } }
        val held = gaps.filter { it <= LOOSEST_FIT }.maxOrNull() ?: 0.0
        // One loose edge cannot set the fit for the patch. Both cylindrical supports must show the mismatch.
        val supports = original.edges.flatMap { edge ->
            source.facesOn(edge).filter { it.surface is Cylinder }.map { it to (it.strays[edge] ?: 0.0) }
        }.groupBy({ it.first }, { it.second })
        val paired = if (supports.size == 2) supports.values.minOf { it.max() } else 0.0
        val gap = maxOf(held, paired)
        return fit.copy(linear = maxOf(fit.linear, gap * FIT_MARGIN))
    }

    private fun radius(rings: Set<Face>, ends: List<Face>, body: Body): Double? {
        val sizes = ends.map { (it.surface as Torus).minor } + rings.flatMap { face ->
            face.edges.mapNotNull { edge ->
                (edge.curve as? Circle)?.radius?.takeIf { body.facesOn(edge).all(rings::contains) }
            }
        }
        return sizes.firstOrNull()?.takeIf { r -> sizes.all { abs(it - r) <= Tolerance.DEFAULT.linear } }
    }

    private class Band(val body: Body, val host: Face, val bore: Cylinder, val rings: Set<Face>, val radius: Double) {
        val edges = mutableMapOf<Edge, Edge>()
        val surfaces = mutableMapOf<Face, Surface>()
        val vertices = mutableMapOf<Vertex, Vertex>()
        private val precision = Tolerance.DEFAULT.linear

        fun closed() = vertices.all { (old, new) ->
            old === new || body.edgesEnding(old).let { it.size == 2 && it.all(edges::containsKey) }
        }

        fun alignBore(wall: Face, fit: Tolerance): Boolean {
            val moved = wall.surface as OffsetSurface
            if (wall.forward || moved.distance >= 0.0) return false
            val original = bore.copy(radius = bore.radius - moved.distance)
            if (!moved.base.liesOn(original, fit) || !moved.base.facesAwayFrom(original)) return false
            surfaces[wall] = bore
            return true
        }

        fun add(face: Face, spine: Curve, error: Double): Boolean {
            val pipe = Pipe(spine, radius, bore, -PI)
            surfaces[face] = pipe
            val uses = face.edges.associateWith { edge -> body.facesOn(edge).singleOrNull { it !== face } }
            if (uses.values.any { it == null }) return false
            val (arcs, rails) = face.edges.partition { uses[it] in rings || uses[it]?.surface is Torus }
            if (arcs.size != 2 || rails.none { uses[it] === host } || rails.all { uses[it] === host }) return false
            val joined = rails.all { edge ->
                val wall = if (uses[edge] === host) host.surface else bore
                contact(ContactCurve(spine, wall), edge, error)?.also { edges[edge] = it } != null
            }
            return joined && arcs.all { edge -> uses[edge]?.let { arc(edge, it, pipe) } == true }
        }

        private fun arc(edge: Edge, neighbour: Face, pipe: Pipe): Boolean {
            val start = vertices[edge.startVertex] ?: return false
            val end = vertices[edge.endVertex] ?: return false
            val arc = edges[edge] ?: section(pipe.spine, start, end) ?: return false
            val torus = neighbour.surface as? Torus
            if (torus != null && !onTorus(arc, torus)) return false
            val circle = arc.curve as Circle
            val middle = wrapped(circle.parameter(edge.midpoint), arc.start, circle.period)
            edges[edge] = arc
            return middle < arc.end && abs(pipe.signedDistance(arc.midpoint)) <= precision
        }

        private fun onTorus(edge: Edge, torus: Torus): Boolean {
            val circle = edge.curve as Circle
            val offset = circle.frame.origin - torus.frame.origin
            return abs(offset.length - torus.major) <= precision && abs(offset dot torus.frame.z) <= precision &&
                abs(circle.frame.z dot offset) <= precision && abs(circle.frame.z dot torus.frame.z) <= Tolerance.DEFAULT.angular
        }

        private fun section(spine: Curve, p: Vertex, q: Vertex): Edge? {
            val small = if (abs(bore.signedDistance(p.position)) < abs(bore.signedDistance(q.position))) p else q
            val u = ContactCurve(spine, bore).parameter(small.position)
            val centre = spine.point(u)
            val x = (p.position - centre).normalized()
            val z = (x cross (q.position - centre)).normalized()
            if ((z cross spine.derivative(u).normalized()).length * radius > precision) return null
            val circle = Circle(Frame(centre, x, z cross x), radius)
            return Edge(circle, 0.0, circle.parameter(q.position), p, q).takeIf { it.endGap <= precision }
        }

        private fun contact(curve: ContactCurve, edge: Edge, error: Double): Edge? {
            val period = curve.period ?: return null
            val from = curve.parameter(edge.startVertex.position)
            val to = curve.parameter(edge.endVertex.position)
            val p = projected(curve, from, edge.startVertex)
            val q = projected(curve, to, edge.endVertex)
            // A free split stays within the tangent span of a ball enlarged by the source error.
            val shift = maxOf(p.position.distanceTo(edge.startVertex.position), q.position.distanceTo(edge.endVertex.position))
            if (shift * shift > error * (2 * radius + error)) return null
            val same = (curve.derivative(from) dot edge.curve.derivative(edge.start)) > 0.0
            val arc = if (same) {
                Edge(curve, from, wrapped(to, from, period), p, q)
            } else {
                Edge(curve, to, wrapped(from, to, period), q, p)
            }
            val middle = wrapped(curve.parameter(edge.midpoint), arc.start, period)
            return arc.takeIf { middle < it.end && it.endGap <= precision }
        }

        private fun projected(curve: ContactCurve, u: Double, v: Vertex) = vertices.getOrPut(v) {
            val point = curve.point(u)
            if (point.distanceTo(v.position) <= precision) v else Vertex(point)
        }
    }
}
