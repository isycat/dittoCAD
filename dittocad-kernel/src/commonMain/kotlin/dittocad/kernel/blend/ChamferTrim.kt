package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.chainedLoops
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.localUses
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

// Follow only the connected piece of the boundary on the ridge's side of the chamfer.
internal class ChamferTrim(
    private val body: Body,
    private val ridge: Edge,
    private val size: Double,
    asked: Tolerance,
    private val incident: (Vertex) -> List<Edge> = body::edgesEnding,
) {
    private val tolerance = asked.over(body)
    private val uses = body.localUses(ridge)

    fun made(name: String): Body? {
        if (ridge.isClosed || uses.size != 2) return null
        val first = uses.singleOrNull { it.second.forward }?.first ?: return null
        val second = uses.singleOrNull { !it.second.forward }?.first ?: return null
        val surface = carrier(first, second) ?: return null
        val side = surface.signedDistance(ridge.midpoint)
        if (abs(side) <= tolerance.linear) return null
        val tangent = ridge.curve.derivative((ridge.start + ridge.end) / 2)
        val convex = ((first.normalAt(ridge.midpoint) cross tangent) dot second.normalAt(ridge.midpoint)) < 0.0
        val label = FaceName(listOf(first.name.value, second.name.value).sorted().joinToString("|", "$name[", "]"))
        if (body.facesCalled(label).isNotEmpty()) return null
        return Trim(surface, side > 0.0).result(label, convex)
    }

    private fun carrier(first: Face, second: Face): Surface? = when (val curve = ridge.curve) {
        is Line -> if (first.surface is Plane && second.surface is Plane) {
            Sweep(ridge, first, second, Section.Flat(size), tolerance).surface
        } else {
            null
        }
        is Circle -> turned(first, second, curve)
        else -> null
    }

    private fun turned(first: Face, second: Face, curve: Circle): Surface? {
        if (!turns(first.surface, curve) || !turns(second.surface, curve)) return null
        val axis = curve.frame.z
        val at = ridge.midpoint
        val radial = (at - curve.frame.origin).normalized()
        val tangent = axis cross radial
        val a = at + (first.normalAt(at) cross tangent).normalized() * size
        val b = at + (tangent cross second.normalAt(at)).normalized() * size
        val height = (b - a) dot axis
        val across = (b - a) dot radial
        val origin = curve.frame.origin + axis * ((a - curve.frame.origin) dot axis)
        val frame = curve.frame.copy(origin = origin)
        val radius = (a - origin) dot radial
        if (minOf(radius, radius + across) <= tolerance.linear) return null
        return when {
            abs(height) <= tolerance.angular * size -> Plane(frame)
            abs(across) <= tolerance.angular * size -> Cylinder(frame, radius)
            else -> Cone(frame, radius, across / height)
        }
    }

    private fun turns(surface: Surface, circle: Circle): Boolean {
        val frame = when (surface) {
            is Plane -> return (surface.frame.z cross circle.frame.z).length <= tolerance.angular
            is Cone -> surface.frame
            is Cylinder -> surface.frame
            else -> return false
        }
        return (frame.z cross circle.frame.z).length <= tolerance.angular && frame.offAxis(circle.frame.origin) <= tolerance.linear
    }

    private inner class Trim(val surface: Surface, val positive: Boolean) {
        private val gone = linkedSetOf(ridge)
        private val shortened = mutableMapOf<Edge, Edge>()
        private val ends = mutableMapOf<Face, MutableList<Vertex>>()
        private val links = mutableMapOf<Face, MutableList<Edge>>()

        fun result(name: FaceName, convex: Boolean): Body? {
            if (!follow()) return null
            val rim = mutableListOf<Coedge>()
            val changed = gone.flatMapTo(linkedSetOf(), body::facesOn) + ends.keys
            val replaced = changed.associateWith { trimmed(it, rim) ?: return null }
            val loop = chainedLoops(rim, emptyList())?.singleOrNull() ?: return null
            val cap = Face(surface, positive == convex, listOf(loop), name)
            val made = carriedBody(body, replaced, listOf(cap))
            return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
        }

        private fun trimmed(face: Face, rim: MutableList<Coedge>): List<Face>? {
            val kept = face.loops.flatMap { it.coedges }.mapNotNull { use ->
                if (use.edge in gone) null else shortened[use.edge]?.let { Coedge(it, use.forward) } ?: use
            }
            if (kept.isEmpty()) return emptyList()
            val seam = ends[face]?.takeIf { it.size == 2 }?.let { between(face, it.first(), it.last()) } ?: return null
            return chainedLoops(kept, links[face].orEmpty() + seam)?.let { loops ->
                rim += loops.flatMap { it.coedges }.single { it.edge === seam }.reversed()
                listOf(face.withLoops(loops))
            }
        }

        private fun follow(): Boolean {
            val queue = ArrayDeque(listOf(ridge.startVertex, ridge.endVertex))
            val visited = mutableSetOf<Vertex>()
            while (queue.isNotEmpty()) {
                val at = queue.removeFirst()
                if (visited.add(at) && !visit(at, queue)) return false
            }
            return true
        }

        private fun visit(at: Vertex, queue: ArrayDeque<Vertex>): Boolean {
            if (!within(at.position) || !removed(at.position)) return false
            val edges = incident(at)
            if (ridge in edges) {
                val next = edges.singleOrNull { it !== ridge && it.curve.coincidesWith(ridge.curve, tolerance) }
                if (next != null) return held(at, edges, next)
            }
            return edges.all { it in gone || followEdge(it, at, queue) }
        }

        private fun followEdge(edge: Edge, at: Vertex, queue: ArrayDeque<Vertex>?): Boolean {
            if (edge in shortened || edge.isClosed) return false
            val contact = curveSurfaceContact(edge.curve, edge.start, edge.end, surface, tolerance)
            if (contact.liesOnSurface) return false
            val start = edge.startVertex === at
            val cut = if (start) contact.parameters.firstOrNull() else contact.parameters.lastOrNull()
            return when {
                cut != null -> split(edge, cut, start)
                queue == null -> false
                else -> {
                    gone += edge
                    queue += if (start) edge.endVertex else edge.startVertex
                    true
                }
            }
        }

        // The ridge continues beyond this flank. Extend the flank to the chamfer and keep the next edge intact.
        private fun held(at: Vertex, edges: List<Edge>, next: Edge): Boolean {
            val flat = uses.singleOrNull { it.first in body.facesOn(next) }?.first ?: return false
            val plane = flat.surface as? Plane ?: return false
            val other = uses.singleOrNull { it.first !== flat }?.first ?: return false
            val border = edges.singleOrNull { it !== ridge && other in body.facesOn(it) } ?: return false
            val flank = body.facesOn(border).singleOrNull { it !== other } ?: return false
            if (!followEdge(border, at, queue = null)) return false
            val contact = section(surface, plane, tolerance)
            val point = crossingNear(contact, flank.surface, at.position, size, tolerance)
            val tip = Vertex(point)
            val side = sectionNear(flank.surface, flat.surface, at.position, size, tolerance, listOf(at.position, point))
            val link = along(side, at, tip, at.position)
            listOf(flat, flank).forEach {
                links.getOrPut(it) { mutableListOf() } += link
                ends.getOrPut(it) { mutableListOf() } += tip
            }
            return true
        }

        private fun removed(point: Vec3): Boolean =
            if (positive) surface.signedDistance(point) > tolerance.linear else surface.signedDistance(point) < -tolerance.linear

        private fun within(point: Vec3): Boolean =
            ridge.curve.point(ridge.curve.parameter(point)).distanceTo(point) <= size + tolerance.linear

        private fun split(edge: Edge, t: Double, start: Boolean): Boolean {
            val at = Vertex(edge.curve.point(t))
            if (!within(at.position) || t <= edge.start || t >= edge.end) return false
            val crossing = surface.normal(surface.parameters(at.position)) dot edge.curve.derivative(t).normalized()
            if (abs(crossing) <= tolerance.angular || (crossing > 0.0) == (positive == start)) return false
            shortened[edge] = if (start) {
                Edge(edge.curve, t, edge.end, at, edge.endVertex)
            } else {
                Edge(edge.curve, edge.start, t, edge.startVertex, at)
            }
            body.facesOn(edge).forEach { face -> ends.getOrPut(face) { mutableListOf() } += at }
            return true
        }

        private fun between(face: Face, a: Vertex, b: Vertex): Edge? {
            val mid = (a.position + b.position) / 2.0
            val through = listOf(a.position, b.position)
            val curve = sectionNear(surface, face.surface, mid, size, tolerance, through)
            val near = if (curve is Circle && uses.any { it.first === face }) ridge.midpoint else mid
            val edge = along(curve, a, b, near)
            return edge.takeIf { within(it.midpoint) }
        }
    }
}
