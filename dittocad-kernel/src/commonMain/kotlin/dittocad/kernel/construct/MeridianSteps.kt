package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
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
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sign
import kotlin.math.sqrt

internal class MeridianSteps(private val body: Body, asked: Tolerance, private val neighbours: (Edge) -> List<Face> = body::facesOn) {
    private val fit = asked.over(body)

    fun moved(name: FaceName, distance: Double): Body? {
        val face = body.faceCalled(name) ?: return null
        val frame = when (val surface = face.surface) {
            is Cylinder -> surface.frame
            is Cone -> surface.frame
            else -> null
        }
        return frame?.let { Band(face, it, distance).moved() }
    }

    private fun beside(face: Face, edge: Edge) = neighbours(edge).singleOrNull { it !== face }

    private inner class Band(val face: Face, val frame: Frame, val distance: Double) {
        private val axis = frame.z
        private val slope = (face.surface as? Cone)?.slope ?: 0.0
        private val rise = hypot(1.0, slope) * if (face.forward) distance else -distance

        fun moved(): Body? {
            val uses = face.loops.singleOrNull()?.coedges ?: return null
            val rims = uses.filter { it.edge.curve is Circle }
            val sides = uses.filter { it.edge.curve is Line }
            if (!distance.isFinite() || abs(distance) <= fit.linear || !hasOppositeRims(uses, rims, sides)) return null
            return landing()?.let { moved(uses, rims, sides, it) }
        }

        private fun landing(): Surface? = when (val surface = face.surface) {
            is Cylinder -> surface.copy(radius = surface.radius + rise)
            is Cone -> surface.copy(radius = surface.radius + rise)
            else -> null
        }

        private fun moved(uses: List<Coedge>, rims: List<Coedge>, sides: List<Coedge>, landing: Surface): Body? {
            val ends = rims.map { rim(it) ?: return null }
            val walls = sides.associateWith { beside(face, it.edge) ?: return null }
            val plan = Plan(uses, ends, landing)
            return when {
                walls.values.all { it.surface is Plane } -> restore(plan, walls)
                walls.all { (side, wall) -> touches(side, wall) } -> build(plan, sides)
                else -> null
            }
        }

        private fun touches(side: Coedge, wall: Face): Boolean {
            val aligned = when (val surface = wall.surface) {
                is Cylinder -> (axis cross surface.frame.z).length <= fit.angular
                is BSplineSurface -> true
                else -> false
            }
            return aligned && smoothAlong(side.edge, face, wall, fit)
        }

        private fun hasOppositeRims(uses: List<Coedge>, rims: List<Coedge>, sides: List<Coedge>): Boolean {
            val paired = rims.size == 2 && sides.size == 2 && rims.size + sides.size == uses.size
            if (!paired || uses.map { it.startVertex }.distinct().size != uses.size) return false
            val corners = rims.flatMap { listOf(it.startVertex, it.endVertex) }
            return sides.all { meridian(it) } && corners.distinct().size == uses.size
        }

        private fun meridian(use: Coedge): Boolean {
            val p = use.startVertex.position
            val q = use.endVertex.position
            val v = radial(p)
            val h = (q - p) dot axis
            return abs(h) > fit.linear && ((q - p) - (axis + v * slope) * h).length <= fit.linear
        }

        private fun radial(p: Vec3): Vec3 {
            val delta = p - frame.origin
            return (delta - axis * (delta dot axis)).normalized()
        }

        private fun coaxial(other: Frame) = (axis cross other.z).length <= fit.angular && frame.offAxis(other.origin) <= fit.linear

        private fun rim(use: Coedge): Rim? {
            val cap = beside(face, use.edge) ?: return null
            val arc = use.edge.curve as Circle
            val dz = shift(arc, cap.surface) ?: return null
            val r = arc.radius + slope * dz + rise
            val moved = Circle(arc.frame.copy(origin = arc.frame.origin + axis * dz), r)
            val p = use.edge.midpoint
            val tangent = arc.derivative((use.edge.start + use.edge.end) / 2.0) * if (use.forward) -1.0 else 1.0
            val toward = cap.normalAt(p) cross tangent.normalized()
            val advance = toward dot (radial(p) * (r - arc.radius) + axis * dz)
            return Rim(use, cap, moved, advance > 0.0).takeIf {
                coaxial(arc.frame) && r.isFinite() && r > fit.linear && abs(advance) > fit.linear
            }
        }

        private fun shift(arc: Circle, surface: Surface): Double? = when (surface) {
            is Cylinder -> linear(surface.frame, 0.0)
            is Cone -> linear(surface.frame, surface.slope)
            is Torus -> circular(arc, surface)
            else -> null
        }

        private fun linear(end: Frame, other: Double): Double? {
            val apart = other * (axis dot end.z) - slope
            return if (coaxial(end) && abs(apart) > fit.angular) rise / apart else null
        }

        // Continue the same line-circle intersection until it reaches tangency.
        private fun circular(arc: Circle, end: Torus): Double? {
            if (!coaxial(end.frame) || end.major - end.minor <= fit.linear) return null
            val x = arc.radius - end.major
            val y = (arc.frame.origin - end.frame.origin) dot axis
            val branch = y + slope * x
            val b = branch + slope * rise
            val c = rise * (2.0 * x + rise)
            val disc = b * b - (1.0 + slope * slope) * c
            if (disc <= fit.linear * fit.linear || abs(branch) <= fit.linear) return null
            val denominator = b + sign(branch) * sqrt(disc)
            return if (abs(denominator) > fit.linear) -c / denominator else (sign(branch) * sqrt(disc) - b) / (1.0 + slope * slope)
        }

        private fun rail(v: Vertex, tip: Vertex, end: Surface): Coedge? {
            val p = v.position
            val q = tip.position
            if (abs(end.signedDistance(q)) > fit.linear || p.distanceTo(q) <= fit.linear) return null
            if (end !is Torus) return line(v, tip)
            return torusRail(v, tip, end)
        }

        private fun torusRail(v: Vertex, tip: Vertex, end: Torus): Coedge? {
            val p = v.position
            val q = tip.position
            val centre = end.frame.origin + radial(p) * end.major
            val x = p - centre
            val y = q - centre
            val normal = x cross y
            if (normal.length <= fit.angular * x.length * y.length) return null
            val arc = Circle(Frame.fromZ(centre, normal, x), end.minor)
            return Coedge(Edge(arc, 0.0, atan2(normal.length, x dot y), v, tip), true)
        }

        private fun build(plan: Plan, sides: List<Coedge>): Body? {
            val rails = plan.ends.flatMap { rim ->
                rim.ends().map { (vertex, p) -> vertex to (rail(vertex, Vertex(p), rim.cap.surface) ?: return null) }
            }.toMap()
            val top = sides.associateWith { side ->
                val a = rails.getValue(side.startVertex).endVertex
                val b = rails.getValue(side.endVertex).endVertex
                val was = side.endVertex.position - side.startVertex.position
                val order = ((b.position - a.position) dot axis) * (was dot axis)
                if (order <= 0.0 || b.position.distanceTo(a.position) <= fit.linear) return null
                line(a, b)
            }
            return raised(plan, top, rails)
        }

        private fun raised(plan: Plan, top: Map<Coedge, Coedge>, rails: Map<Vertex, Coedge>): Body? {
            val panels = top.keys.mapIndexed { i, side ->
                val a = rails.getValue(side.startVertex)
                val b = rails.getValue(side.endVertex)
                val path = Loop(listOf(side, b, top.getValue(side).reversed(), a.reversed()))
                val along = side.endVertex.position - side.startVertex.position
                val normal = along cross (a.endVertex.position - a.startVertex.position)
                val name = FaceName("${face.name.value}~step$i")
                if (body.facesCalled(name).isNotEmpty()) return null
                Face(Plane(Frame.fromZ(side.edge.midpoint, normal)), true, listOf(path), name)
            }
            return join(plan, top, rails, panels, emptyList())
        }

        private fun restore(plan: Plan, walls: Map<Coedge, Face>): Body? {
            val rails = walls.flatMap { (side, panel) -> rails(side, panel) ?: return null }.toMap()
            val top = walls.mapValues { (side, panel) ->
                val a = rails.getValue(side.startVertex).endVertex
                val b = rails.getValue(side.endVertex).endVertex
                base(panel, a, b, plan.landing) ?: return null
            }
            val reaches = plan.ends.all { rim ->
                rim.ends().all { (v, p) -> rails.getValue(v).endVertex.position.distanceTo(p) <= fit.linear }
            }
            return if (reaches) join(plan, top, rails, emptyList(), walls.values.toList()) else null
        }

        private fun rails(side: Coedge, panel: Face): List<Pair<Vertex, Coedge>>? {
            val rim = panel.loops.singleOrNull()?.coedges ?: return null
            val plane = panel.surface as Plane
            val radial = abs(plane.signedDistance(frame.origin)) <= fit.linear && abs(plane.frame.z dot axis) <= fit.angular
            val fourSides = rim.size == 4
            if (!radial || !fourSides) return null
            return listOf(side.startVertex, side.endVertex).map { v ->
                val rail = rim.singleOrNull { it.edge !== side.edge && (it.startVertex === v || it.endVertex === v) } ?: return null
                v to if (rail.startVertex === v) rail else rail.reversed()
            }
        }

        private fun base(panel: Face, a: Vertex, b: Vertex, landing: Surface): Coedge? {
            val base = panel.loops.single().coedges.singleOrNull { it.startVertex === a && it.endVertex === b } ?: return null
            val other = beside(panel, base.edge) ?: return null
            val p = base.edge.midpoint
            val normal = landing.normal(landing.parameters(p)) * if (face.forward) 1.0 else -1.0
            val smooth = normal.distanceTo(other.normalAt(p)) <= maxOf(fit.angular, fit.linear / a.position.distanceTo(b.position))
            return base.takeIf { it.edge.curve is Line && meridian(it) && smooth }
        }

        private fun join(plan: Plan, top: Map<Coedge, Coedge>, rails: Map<Vertex, Coedge>, added: List<Face>, dropped: List<Face>): Body? {
            val patches = Patches()
            val arcs = plan.ends.associate { rim ->
                val from = rails.getValue(rim.use.startVertex)
                val to = rails.getValue(rim.use.endVertex)
                val arc = rim.lifted(rails)
                val extension = added.isNotEmpty() && !rim.shrinks
                val path = if (extension) listOf(to, arc.reversed(), from.reversed()) else listOf(arc.reversed())
                patches.replace(rim.cap, rim.use.reversed(), path)
                if (!extension && !listOf(from, to).all { adjusted(patches, rim, it, dropped) }) return null
                rim.use to arc
            }
            val run = Loop(plan.uses.map { arcs[it] ?: top.getValue(it) })
            val made = Face(plan.landing, face.forward, listOf(run), face.name, face.origins)
            val changes = patches.made() + (face to listOf(made)) + dropped.associateWith { emptyList<Face>() }
            val built = carriedBody(body, changes, added)
            return built.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
        }

        private fun adjusted(patches: Patches, rim: Rim, rail: Coedge, dropped: List<Face>): Boolean = when {
            dropped.isEmpty() -> patches.shorten(rim.cap, rail)
            !rim.shrinks -> patches.lengthen(rim.cap, rail, dropped)
            rail.edge !in rim.cap.edges -> false
            else -> {
                patches.replace(rim.cap, rail, emptyList())
                true
            }
        }
    }

    private class Plan(val uses: List<Coedge>, val ends: List<Rim>, val landing: Surface)

    private class Rim(val use: Coedge, val cap: Face, val new: Circle, val shrinks: Boolean) {
        fun ends() = listOf(
            use.edge.startVertex to new.point(use.edge.start),
            use.edge.endVertex to new.point(use.edge.end),
        )

        fun lifted(rails: Map<Vertex, Coedge>): Coedge {
            val edge = use.edge
            val v = rails.getValue(edge.startVertex).endVertex
            val w = rails.getValue(edge.endVertex).endVertex
            return Coedge(Edge(new, edge.start, edge.end, v, w), use.forward)
        }
    }

    private fun line(a: Vertex, b: Vertex): Coedge {
        val delta = b.position - a.position
        return Coedge(Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b), true)
    }

    private inner class Patches {
        private val edits = mutableMapOf<Face, MutableMap<Edge, Pair<Boolean, List<Coedge>>>>()

        fun replace(owner: Face, old: Coedge, path: List<Coedge>) {
            edits.getOrPut(owner) { mutableMapOf() }[old.edge] = old.forward to path
        }

        fun made() = edits.mapValues { (owner, paths) ->
            fun adjusted(edge: Coedge): List<Coedge> {
                val (sense, path) = paths[edge.edge] ?: return listOf(edge)
                return if (edge.forward == sense) path else path.asReversed().map { it.reversed() }
            }
            val loops = owner.loops.map { loop -> Loop(loop.coedges.flatMap(::adjusted)) }
            listOf(owner.withLoops(loops))
        }

        private fun side(cap: Face, rail: Coedge): Coedge? {
            val a = rail.startVertex
            val edge = cap.edges.singleOrNull { it.curve is Line && (it.startVertex === a || it.endVertex === a) } ?: return null
            return Coedge(edge, edge.startVertex === a)
        }

        fun shorten(cap: Face, rail: Coedge): Boolean {
            val span = side(cap, rail) ?: return false
            val wall = beside(cap, span.edge) ?: return false
            val a = span.startVertex.position
            val along = span.endVertex.position - a
            val reach = rail.endVertex.position - a
            val within = (reach dot along) > 0.0 && reach.length < along.length - fit.linear
            val shortens = within && (reach cross along.normalized()).length <= fit.linear
            if (shortens) {
                val stub = line(rail.endVertex, span.endVertex)
                replace(cap, span, listOf(stub))
                replace(wall, span, listOf(rail, stub))
            }
            return shortens
        }

        fun lengthen(cap: Face, rail: Coedge, dropped: List<Face>): Boolean {
            val stub = side(cap, rail) ?: return false
            val wall = beside(cap, stub.edge) ?: return false
            val a = stub.startVertex.position
            val along = stub.endVertex.position - a
            val reach = rail.endVertex.position - a
            val aligned = (reach dot along) < 0.0 && (reach cross along.normalized()).length <= fit.linear
            val onWall = wall.loops.any { loop -> loop.coedges.any { it.edge == rail.edge } }
            val shared = onWall && rail.edge.curve is Line && wall !in dropped
            if (aligned && shared) {
                val span = line(rail.endVertex, stub.endVertex)
                replace(cap, stub, listOf(span))
                replace(wall, stub, listOf(span))
                replace(wall, rail, emptyList())
            }
            return aligned && shared
        }
    }
}
