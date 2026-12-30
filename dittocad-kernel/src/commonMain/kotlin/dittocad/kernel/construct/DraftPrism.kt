package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.reaching
import kotlin.math.abs

// The prism numbers its sides in coedge order, including a full turn around a hole.
internal class DraftPrism private constructor(
    private val source: Face,
    val sides: Set<Face>,
    private val axis: Vec3,
    private val fit: Tolerance,
) {
    private val edges = source.loops.flatMap { loop -> loop.coedges.map { it.edge } }

    private fun fixed(face: Face): Boolean {
        val role = face.name.value.removePrefix(prefix(source))
        val index = role.toIntOrNull()
        val edge = index?.let(edges::getOrNull) ?: return false
        MoveWork.edgesRead++
        if (index.toString() != role || face.name !in face.origins) return false
        val surface = face.surface
        val curve = edge.curve
        return when {
            surface is Plane && curve is Line -> edge.squareTo(surface)
            surface is Cylinder && curve is Circle -> cylinderOn(surface, curve)
            surface is BSplineSurface && curve is BSplineCurve -> extrusionOn(surface, edge)
            else -> false
        }
    }

    private fun Edge.squareTo(plane: Plane): Boolean = abs(axis dot plane.frame.z) <= fit.angular &&
        abs(plane.signedDistance(startVertex.position)) <= fit.linear &&
        abs(plane.signedDistance(endVertex.position)) <= fit.linear

    private fun cylinderOn(side: Cylinder, rim: Circle): Boolean {
        val onAxis = (side.frame.z cross axis).length <= fit.angular && (rim.frame.z cross axis).length <= fit.angular
        return onAxis && abs(side.radius - rim.radius) <= fit.linear &&
            ((side.frame.origin - rim.frame.origin) cross axis).length <= fit.linear
    }

    private fun extrusionOn(side: BSplineSurface, edge: Edge): Boolean {
        if (side.knotsV != listOf(0.0, 0.0, 1.0, 1.0)) return false
        val rim = edge.curve.asSpline(edge.start, edge.end, fit.linear)
        val sameBasis = side.degreeU == rim.degree && side.degreeV == 1 && side.knotsU == rim.knots
        if (!sameBasis || side.weights != rim.weights?.map { listOf(it, it) } || side.net.size != rim.points.size) return false
        return side.net.indices.all { i ->
            val row = side.net[i]
            row.size == 2 && row.all { ((it - rim.points[i]) cross axis).length <= fit.linear }
        }
    }

    fun clearance(cap: Face, changes: Map<Face, List<Face>>, neutral: Frame?): ((Face, Edge) -> Boolean)? {
        val placed = changes[cap]?.singleOrNull() ?: return null
        val oldPlane = cap.surface as? Plane ?: return null
        val newPlane = placed.surface as? Plane ?: return null
        if (neutral == null) return null
        val oldAxis = oldPlane.frame.z dot axis
        val newAxis = newPlane.frame.z dot axis
        if (oldAxis * newAxis <= fit.angular) return null
        return PrismClearance(source, cap, placed, changes, Plane(neutral), fit)::misses
    }

    private fun normalSweep(): Boolean {
        val normals = sides.mapNotNull { it.surface as? Plane }.map { it.frame.z }.filter { (it dot axis) == 0.0 }
        val first = normals.firstOrNull() ?: return false
        return normals.any { (it cross first).length > fit.angular }
    }

    private fun plainHoles(): Boolean {
        val holes = source.loops.filter { loop ->
            val edge = loop.coedges.singleOrNull()?.edge
            edge != null && edge.isClosed && edge.curve is Circle
        }
        return holes.isNotEmpty() && source.loops.size == holes.size + 1
    }

    companion object {
        private fun prefix(source: Face) = source.name.value + ".prism.side"

        // A new edge joining two swept sides cannot inherit the gap of a distant imported edge.
        fun sidesMeet(from: Body, made: Body, source: Face, asked: Tolerance): Boolean {
            if (source.surface !is Plane) return true
            val prefix = prefix(source)
            val count = source.loops.sumOf { it.coedges.size }
            val sides = (0 until count).flatMapTo(LinkedHashSet()) { i -> made.facesAnswering(FaceName("$prefix$i")) }
            if (sides.size < 2) return true
            return sides.none { side ->
                side.edges.any { edge ->
                    MoveWork.edgesRead++
                    edge.endGap > asked.linear && !from.holds(edge) && made.facesOn(edge).any { it !== side && it in sides }
                }
            }
        }

        fun held(from: Body, made: Body, source: Face, local: Set<Face>, fit: Tolerance): DraftPrism? {
            val plane = source.surface as? Plane ?: return null
            val prefix = prefix(source)
            val sides = local.filterTo(LinkedHashSet()) { it.name.value.startsWith(prefix) }
            if (sides.isEmpty()) return null
            val prism = DraftPrism(source, sides, plane.frame.z, fit)
            return prism.takeIf {
                prism.normalSweep() && prism.plainHoles() && sides.all { side ->
                    from.facesAnswering(side.name).isEmpty() && made.facesCalled(side.name).size == 1 && prism.fixed(side)
                }
            }
        }
    }
}

// In an ordinary straight sweep a point outside the projected stock cannot be cut by the prism.
private class PrismClearance(
    private val source: Face,
    private val was: Face,
    private val now: Face,
    private val changes: Map<Face, List<Face>>,
    private val neutral: Plane,
    private val fit: Tolerance,
) {
    private val base = (source.surface as Plane).frame.z
    private val first = was.surface as Plane
    private val next = now.surface as Plane
    private val sign = if (was.forward == now.forward) 1.0 else -1.0
    private val margin = fit.linear

    fun misses(face: Face, edge: Edge): Boolean {
        if (edge.curve !is Line) return false
        val a = edge.startVertex
        val b = edge.endVertex
        val before = Ends(first.signedDistance(a.position), first.signedDistance(b.position))
        val after = Ends(sign * next.signedDistance(a.position), sign * next.signedDistance(b.position))
        if (!sameSide(before.low, after.low) || !sameSide(before.high, after.high)) return heldAtEnd(face, edge, before, after)
        val kept = face !in changes || edge in changes.getValue(face).singleOrNull()?.edges.orEmpty()
        if (!kept || (before.low > margin) == (before.high > margin)) return false
        // At fixed plane distances the intersection parameter on a line is affine.
        val range = before.cuts() + after.cuts()
        val d = b.position - a.position
        val p = a.position + d * range.min()
        val q = a.position + d * range.max()
        return listOf(source, was, now).all { cap -> cap.outside(p, q) }
    }

    private inner class Ends(val low: Double, val high: Double) {
        fun cuts() = listOf((low - margin) / (low - high), (low + margin) / (low - high))
    }

    private fun sameSide(a: Double, b: Double): Boolean = (a > margin && b > margin) || (a < -margin && b < -margin)

    // A vertex on the neutral line does not travel. The far end of this straight edge must stay strictly to one side.
    private fun heldAtEnd(face: Face, edge: Edge, before: Ends, after: Ends): Boolean {
        val (a, b) = following(face, edge) ?: return false
        if (a.position.distanceTo(edge.startVertex.position) > margin) return false
        if (b.position.distanceTo(edge.endVertex.position) > margin) return false
        return when {
            sameSide(before.high, after.high) -> fixed(edge.startVertex, a) && sameSide(before.high, sign * next.signedDistance(b.position))
            sameSide(before.low, after.low) -> fixed(edge.endVertex, b) && sameSide(before.low, sign * next.signedDistance(a.position))
            else -> false
        }
    }

    private fun following(face: Face, edge: Edge): Pair<Vertex, Vertex>? {
        if (face !in changes) return edge.startVertex to edge.endVertex
        val changed = changes.getValue(face).singleOrNull() ?: return null
        return face.loops.indices.flatMap { i ->
            face.loops[i].coedges.mapIndexedNotNull { j, use ->
                if (use.edge !== edge) return@mapIndexedNotNull null
                val other = changed.loops.getOrNull(i)?.coedges?.getOrNull(j) ?: return@mapIndexedNotNull null
                if (other.edge.curve !is Line) return@mapIndexedNotNull null
                if (use.forward) other.startVertex to other.endVertex else other.endVertex to other.startVertex
            }
        }.singleOrNull()
    }

    private fun fixed(vertex: Vertex, replacement: Vertex): Boolean {
        fun Face.corner(point: Vertex, plane: Plane): Boolean =
            onPivot(point.position) && abs(plane.signedDistance(point.position)) <= margin &&
                edges.any { it.startVertex === point || it.endVertex === point }
        return was.corner(vertex, first) && now.corner(replacement, next)
    }

    private fun onPivot(point: Vec3): Boolean {
        val sine = (base cross neutral.frame.z).length
        if (sine <= fit.angular) return false
        val height = (source.surface as Plane).signedDistance(point)
        val offset = neutral.signedDistance(point - base * height) / sine
        return height * height + offset * offset <= margin * margin
    }

    private fun Face.outside(a: Vec3, b: Vec3): Boolean {
        val plane = surface as Plane
        val align = plane.frame.z dot base
        if (abs(align) <= fit.angular) return false
        fun onPlane(p: Vec3) = p - base * (plane.signedDistance(p) / align)
        val p = onPlane(a)
        val q = onPlane(b)
        val near = (margin + reach) / abs(align)
        val span = Aabb.of(listOf(p, q))
        val rim = edgeTree.overlapping(span, near)
        return rim.none {
            MoveWork.edgesRead++
            val edge = edges[it]
            (this === source && edge.isClosed) || edge.reaching(near)(span)
        } && locate(p, fit) == Containment.OUTSIDE
    }
}
