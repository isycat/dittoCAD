package dittocad.kernel.construct

import dittocad.kernel.blend.meet
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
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

internal class ClosedBevel(
    private val body: Body,
    private val face: Face,
    asked: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val fit = asked.over(body)

    fun pulled(distance: Double): Body? {
        if (!distance.isFinite() || distance <= fit.linear) return null
        val loop = face.loops.singleOrNull()?.coedges ?: return null
        val quadrilateral = 4
        if (loop.size != quadrilateral || loop.any { it.edge.curve !is Line }) return null
        return between(loop, distance)
    }

    private fun between(loop: List<Coedge>, distance: Double): Body? {
        val around = loop.associateWith { use -> neighbours(use.edge).singleOrNull { it !== face } ?: return null }
        val index = loop.indexOfFirst { around.getValue(it).surface is Cone }
        if (index < 0 || around.values.toSet().size != loop.size) return null
        return join(loop.drop(index) + loop.take(index), around, distance)
    }

    private fun join(loop: List<Coedge>, around: Map<Coedge, Face>, distance: Double): Body? {
        val (end, back, start, front) = loop
        val a = around.getValue(front)
        val b = around.getValue(back)
        val corner = corner(a, b, front, back) ?: return null
        val along = front.endVertex.position - front.startVertex.position
        if (along.length <= fit.linear) return null
        val axis = along.normalized()
        val endStop = stop(end, around.getValue(end), corner, axis)
        val begin = stop(start, around.getValue(start), corner, -axis)
        return if (begin != null && endStop != null && closes(begin, endStop, axis, distance)) {
            closed(front to a, back to b, begin, endStop)
        } else {
            null
        }
    }

    private fun closes(begin: Stop, end: Stop, axis: Vec3, distance: Double): Boolean {
        if (((end.tip.position - begin.tip.position) dot axis) <= fit.linear) return false
        val at = end.use.edge.midpoint
        val normal = face.normalAt(at)
        val heights = listOf(end, begin).map { (it.tip.position - at) dot normal }
        return heights.min() > fit.linear && heights.max() <= distance && heights.max() - heights.min() <= fit.linear
    }

    private fun corner(a: Face, b: Face, front: Coedge, back: Coedge): Vec3? {
        val first = a.surface as? Plane ?: return null
        val second = b.surface as? Plane ?: return null
        val along = (front.edge.curve as Line).direction
        val parallel = (along cross (back.edge.curve as Line).direction).length <= fit.angular
        val offset = back.edge.midpoint - front.edge.midpoint
        val behindA = (offset dot a.normalAt(front.edge.midpoint)) < -fit.linear
        val inside = behindA && (offset dot b.normalAt(back.edge.midpoint)) > fit.linear
        val crossing = abs((first.frame.z cross second.frame.z) dot along) > fit.angular
        return if (parallel && inside && crossing) meet(first, second, Plane(Frame.fromZ(front.edge.midpoint, along))) else null
    }

    private fun closed(first: Pair<Coedge, Face>, second: Pair<Coedge, Face>, begin: Stop, stop: Stop): Body? {
        val (front, a) = first
        val (back, b) = second
        val ridge = line(stop.tip, begin.tip)
        val changes = mapOf(
            face to emptyList(),
            a to listOf(a.replacing(front, listOf(stop.last.reversed(), ridge, begin.first.reversed()))),
            b to listOf(b.replacing(back, listOf(begin.last.reversed(), ridge.reversed(), stop.first.reversed()))),
        )
        val ends = listOf(begin, stop)
        val walls = ends.filter { it.wall.surface is Plane }.associate { end ->
            end.wall to listOf(end.wall.replacing(end.use, listOf(end.first, end.last)))
        }
        val caps = ends.filter { it.wall.surface is Cone }.map { it.cap() ?: return null }
        val made = carriedBody(body, changes + walls, caps)
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }

    // A tangent cone stays as it is. A crossing plane grows across the triangular end.
    private fun stop(use: Coedge, wall: Face, corner: Vec3, axis: Vec3): Stop? {
        val at = use.startVertex.position
        val plane = endPlane(use, wall, axis) ?: return null
        val rate = plane.frame.z dot axis
        if (abs(rate) <= fit.angular) return null
        val point = corner - axis * (plane.signedDistance(corner) / rate)
        val distinct = point.distanceTo(at) > fit.linear && point.distanceTo(use.endVertex.position) > fit.linear
        return if (distinct) Stop(use, wall, Vertex(point)) else null
    }

    private fun endPlane(use: Coedge, wall: Face, axis: Vec3): Plane? {
        val at = use.startVertex.position
        return when (val surface = wall.surface) {
            is Plane -> surface.takeIf { (wall.normalAt(at) dot axis) > fit.angular }
            is Cone -> {
                val square = abs((use.endVertex.position - at) dot axis) <= fit.linear
                if (square && smoothAlong(use.edge, face, wall, fit)) Plane(Frame.fromZ(at, axis)) else null
            }
            else -> null
        }
    }

    private inner class Stop(val use: Coedge, val wall: Face, val tip: Vertex) {
        val first = line(use.endVertex, tip)
        val last = line(tip, use.startVertex)

        fun cap(): Face? {
            val name = FaceName("${face.name.value}~end.${wall.name.value}")
            if (body.facesCalled(name).isNotEmpty()) return null
            val p = use.startVertex.position
            val normal = (use.endVertex.position - p) cross (tip.position - p)
            return Face(Plane(Frame.fromZ(p, normal)), true, listOf(Loop(listOf(use, first, last))), name)
        }
    }

    private fun line(a: Vertex, b: Vertex): Coedge {
        val delta = b.position - a.position
        return Coedge(Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b), true)
    }

    private fun Face.replacing(use: Coedge, path: List<Coedge>) = withLoops(
        loops.map { loop -> Loop(loop.coedges.flatMap { if (it.edge === use.edge) path else listOf(it) }) },
    )
}
