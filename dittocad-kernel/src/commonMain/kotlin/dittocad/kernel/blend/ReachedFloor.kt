package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.math.Aabb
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
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.spanAlong
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt

// When a chamfer covers the whole floor, project its boundary along the walls onto the bevel.
internal class ReachedFloor(
    private val body: Body,
    asked: Tolerance,
    private val meeting: (Aabb, Double) -> List<Face> = body::facesMeeting,
) {
    private val tolerance = asked.over(body)
    private val fit = tolerance.linear

    fun made(edge: Edge, distance: Double, name: String): Body? {
        if (edge.isClosed || distance <= fit) return null
        val arc = edge.curve
        if (arc !is Circle || distance >= arc.radius - fit) return null
        val faces = body.facesOn(edge)
        val floor = faces.singleOrNull { it.surface is Plane } ?: return null
        val wall = faces.singleOrNull { it.surface is Cylinder && it.forward }
        return wall?.let { candidate(Cut(floor, edge, it, distance), name) }
    }

    fun fill(edge: Edge, distance: Double, name: String): Body? {
        if (edge.curve !is Line || distance <= fit) return null
        val faces = body.facesOn(edge)
        if (faces.size != 2 || faces.any { it.surface !is Plane }) return null
        return faces.firstNotNullOfOrNull { floor ->
            val wall = faces.single { it !== floor }
            candidate(Cut(floor, edge, wall, distance), name)
        }
    }

    private fun candidate(cut: Cut, name: String): Body? {
        val made = outcomeOf { cut.made(name) }.orNull()
        return made?.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private inner class Cut(val floor: Face, val rim: Edge, val wall: Face, val distance: Double) {
        private val circle = rim.curve as? Circle
        private val anchor = circle?.frame?.origin ?: rim.midpoint
        private val axis = -floor.normalAt(rim.midpoint)
        private val toward = wall.normalAt(rim.midpoint)
        private val cone by lazy { circle?.let { Cone(Frame.fromZ(anchor, axis), it.radius - distance, 1.0) } }

        fun made(name: String): Body? {
            if (floor.loops.size != 1 || !aligned()) return null
            if (!reaches(rim.startVertex) || !reaches(rim.endVertex)) return null
            val label = FaceName(listOf(floor.name.value, wall.name.value).sorted().joinToString("|", "$name[", "]"))
            val sides = supports() ?: return null
            return if (body.facesCalled(label).isEmpty() && clear(sides.values.toSet())) lift(sides, label) else null
        }

        private fun aligned(): Boolean {
            val side = wall.surface as? Cylinder ?: return abs(toward dot axis) <= tolerance.angular
            return (side.frame.z cross axis).length <= tolerance.angular &&
                side.frame.offAxis(anchor) <= fit && circle != null && abs(side.radius - circle.radius) <= fit
        }

        private fun reaches(at: Vertex): Boolean {
            val next = body.edgesEnding(at).singleOrNull { it !== rim && floor in body.facesOn(it) } ?: return false
            val side = body.facesOn(next).singleOrNull { it !== floor } ?: return false
            if (circle == null && (wall.normalAt(at.position) - side.normalAt(at.position)).length <= tolerance.angular) return false
            return supported(next, side)
        }

        private fun supports(): Map<Edge, Face>? {
            return floor.edges.associateWith { edge ->
                val side = body.facesOn(edge).singleOrNull { it !== floor }
                side?.takeIf { supported(edge, it) } ?: return null
            }
        }

        private fun supported(edge: Edge, face: Face): Boolean {
            val surface = face.surface
            val upright = when (surface) {
                is Plane -> edge.curve is Line && abs(surface.frame.z dot axis) <= tolerance.angular
                is Cylinder -> edge.curve is Circle && (surface.frame.z cross axis).length <= tolerance.angular
                else -> false
            }
            return upright && inside(edge)
        }

        private fun offset(p: Vec3) = (p - anchor) dot toward

        private fun inside(edge: Edge): Boolean {
            val stations = listOf(edge.start, edge.end) + edge.extremes(toward)
            val arc = circle ?: return stations.all {
                val reach = offset(edge.curve.point(it))
                reach >= -fit && reach < distance - fit
            }
            // A supporting plane bounds the whole flat on the wide side of the cone's inner circle.
            val centre = (edge.curve as? Circle)?.let { it.frame.origin - anchor }
            val radial = if (centre != null && centre.length > fit) edge.extremes(centre.normalized()) else emptyList()
            return (stations + radial).all {
                val p = edge.curve.point(it)
                offset(p) > arc.radius - distance + fit && (p - anchor).length <= arc.radius + fit
            }
        }

        private fun clear(neighbours: Set<Face>): Boolean {
            val box = floor.bounds
            val step = if (circle == null) -axis * distance else axis * distance
            val swept = box.union(Aabb(box.min + step, box.max + step))
            val outer = floor.edges.maxBy { (it.curve as? Circle)?.radius ?: 0.0 }
            val across = (outer.curve as? Circle)?.let { (outer.midpoint - it.frame.origin).normalized() } ?: toward
            val sides = listOf(across, axis cross across, axis).mapNotNull { normal ->
                val from = floor.spanAlong(normal) ?: return@mapNotNull null
                val shift = step dot normal
                normal to (from.start + minOf(0.0, shift)..from.endInclusive + maxOf(0.0, shift))
            }
            return meeting(swept, fit).all { face ->
                face === floor || face in neighbours || sides.any { (normal, sweep) ->
                    val other = face.spanAlong(normal) ?: return@any false
                    sweep.endInclusive + fit < other.start || other.endInclusive + fit < sweep.start
                }
            }
        }

        private fun point(p: Vec3): Vec3 {
            val height = cone?.let { it.frame.offAxis(p) - it.radius } ?: (offset(p) - distance)
            return p + axis * height
        }

        private fun lift(sides: Map<Edge, Face>, label: FaceName): Body? {
            val sites = floor.loops.single().coedges.map { it.startVertex }
            val tips = sites.associateWith { Vertex(point(it.position)) }
            val posts = rails(tips, sides.keys) ?: return null
            val cuts = sides.mapValues { (edge, side) ->
                trace(edge, side, tips.getValue(edge.startVertex), tips.getValue(edge.endVertex)) ?: return null
            }
            val surface = cone ?: Plane(Frame.fromZ(anchor - axis * distance, (toward - axis).normalized()))
            val bevel = Face(surface, true, outline(floor, cuts), label)
            val lifted = posts + cuts
            val changed = sides.values.toSet().associateWith { listOf(it.withLoops(outline(it, lifted))) }
            return carriedBody(body, changed + (floor to emptyList()), listOf(bevel))
        }

        private fun outline(face: Face, changed: Map<Edge, Edge>) = face.loops.map { loop ->
            if (loop.coedges.none { it.edge in changed }) {
                loop
            } else {
                Loop(loop.coedges.map { Coedge(changed[it.edge] ?: it.edge, it.forward) })
            }
        }

        private fun rails(tips: Map<Vertex, Vertex>, border: Set<Edge>): Map<Edge, Edge>? {
            return tips.map { (at, tip) ->
                val old = body.edgesEnding(at).singleOrNull { it !in border } ?: return null
                old to (post(old, at, tip) ?: return null)
            }.toMap()
        }

        private fun post(old: Edge, at: Vertex, tip: Vertex): Edge? {
            val first = at === old.startVertex
            val far = if (first) old.endVertex else old.startVertex
            val away = far.position - at.position
            if (old.curve !is Line || (axis dot away) >= -fit || (axis cross away).length > fit) return null
            if (((far.position - tip.position) dot axis) >= -fit) return null
            val a = if (first) tip else far
            val b = if (first) far else tip
            val span = b.position - a.position
            return Edge(Line(a.position, span.normalized()), 0.0, span.length, a, b)
        }

        private fun trace(edge: Edge, side: Face, a: Vertex, b: Vertex): Edge? {
            val cone = this.cone ?: return flat(edge, side, a, b)
            val plane = side.surface as? Plane
            if (plane != null) return ConeSection(cone, plane, tolerance).edge(a, b)
            val curve = edge.curve as Circle
            val raised = if (edge === rim) {
                Circle(curve.frame.copy(origin = anchor + axis * distance), curve.radius)
            } else {
                hermiteThrough({ point(curve.point(it)) }, { rate(curve, it) }, edge.start, edge.end, fit)
            }
            return Edge(raised, edge.start, edge.end, a, b)
        }

        private fun flat(edge: Edge, side: Face, a: Vertex, b: Vertex): Edge {
            if (side.surface is Plane) {
                val step = b.position - a.position
                return Edge(Line(a.position, step.normalized()), 0.0, step.length, a, b)
            }
            val circle = edge.curve as Circle
            val centre = circle.frame.origin
            val phase = circle.parameter(centre + toward)
            val x = (toward + axis).normalized()
            val y = circle.frame.z cross toward
            val ellipse = Ellipse(Frame(point(centre), x, y), circle.radius * sqrt(2.0), circle.radius)
            return Edge(ellipse, edge.start - phase, edge.end - phase, a, b)
        }

        private fun rate(curve: Circle, t: Double): Vec3 {
            val radial = (curve.point(t) - anchor).normalized()
            val speed = curve.derivative(t)
            return speed + axis * (speed dot radial)
        }
    }
}
