package dittocad.kernel.construct

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.ParameterSpan
import dittocad.kernel.geometry.SpanPatch
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.spans
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.hasOverlapping
import dittocad.kernel.math.least
import dittocad.kernel.math.most
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.localUses
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.outwardSample
import dittocad.kernel.topology.reaching
import kotlin.math.hypot

internal class WallPockets(private val wall: Face, thickness: Double, private val fit: Tolerance) {
    private val radius = thickness - fit.linear - wall.reach
    private val region = wall.extent.grown(thickness)

    fun removeFrom(body: Body, nearby: (Aabb, Double) -> List<Face> = body::facesMeeting): Body {
        if (radius <= fit.linear || !radius.isFinite() || wall.edges.isEmpty()) return body
        val shells = body.shelledHeld.value
        if (shells.count == 1) return body
        val groups = nearby(region, fit.linear).groupBy(shells::shellOf)
        val gone = groups.flatMap { (id, faces) ->
            val bounds = if (closed(body, faces)) covered(faces) else null
            val alone = bounds != null && separate(faces, nearby(bounds, fit.linear).filter { shells.shellOf(it) != id })
            if (alone) faces else emptyList()
        }
        val keepAll = gone.isEmpty() || gone.size == body.faces.size
        return if (keepAll) body else carriedBody(body, gone.associateWith { emptyList() }, emptyList())
    }

    private fun closed(body: Body, faces: List<Face>): Boolean {
        val local = faces.toSet()
        return faces.all { face ->
            face.edges.isNotEmpty() && face.edges.all { edge ->
                val uses = body.localUses(edge)
                uses.size == 2 && uses.first().second.forward != uses.last().second.forward && uses.all { it.first in local }
            }
        }
    }

    private fun separate(faces: List<Face>, beside: List<Face>): Boolean {
        val pocket = Body(faces)
        return pocket.outwardSample(faces, fit)?.second == true && beside.all { other ->
            val point = other.edges.firstOrNull()?.midpoint
            point != null && pocket.locate(point, fit) == Containment.OUTSIDE
        }
    }

    private fun covered(faces: List<Face>): Aabb? {
        val whole = faces.map { it.extent }.reduce(Aabb::union)
        if (within(whole)) return whole
        if (faces.any { f -> f.edges.any { wall.edgeTree.holding(it.midpoint, radius).isEmpty() } }) return null
        // A box of half the radius meeting the inner half of a ball lies wholly in the ball.
        val boxes = faces.flatMap { face -> PocketBounds(face, radius / 2, fit).boxes() }
        val span = boxes.reduce(Aabb::union)
        val axis = (0..2).maxBy { span.most(it) - span.least(it) }
        return span.takeIf { slices(boxes, axis, span.least(axis), span.most(axis)) }
    }

    // A line across the slice meets the boundary on both sides of any interior point. One ball contains the whole segment.
    private fun slices(boxes: List<Aabb>, axis: Int, low: Double, high: Double): Boolean {
        stillWanted()
        if (boxes.isEmpty() || within(boxes.reduce(Aabb::union).clipped(axis, low, high))) return true
        val mid = (low + high) / 2
        if (high - low <= fit.linear || mid <= low || mid >= high) return false
        val left = boxes.filter { it.least(axis) <= mid }
        val right = boxes.filter { it.most(axis) >= mid }
        return slices(left, axis, low, mid) && slices(right, axis, mid, high)
    }

    private fun Aabb.clipped(axis: Int, low: Double, high: Double): Aabb = when (axis) {
        0 -> Aabb(maxOf(minX, low), minY, minZ, minOf(maxX, high), maxY, maxZ)
        1 -> Aabb(minX, maxOf(minY, low), minZ, maxX, minOf(maxY, high), maxZ)
        else -> Aabb(minX, minY, maxOf(minZ, low), maxX, maxY, minOf(maxZ, high))
    }

    private fun within(box: Aabb): Boolean = wall.edgeTree.holding(box.center, radius).any { index ->
        val edge = wall.edges[index]
        val center = edge.curve.point(edge.parameterOf(box.center))
        box.corners.all { it.distanceTo(center) < radius }
    }
}

private class PocketBounds(private val face: Face, private val width: Double, private val fit: Tolerance) {
    private val margin = fit.linear + face.reach
    private val borders by lazy { face.edges.map(::border) }

    fun boxes(): List<Aabb> = when (val surface = face.surface) {
        is BSplineSurface -> if (face.tiled || surface.weights?.any { row -> row.any { it <= 0.0 } } == true) {
            listOf(face.extent)
        } else {
            surface.spans.flatMap(::spline)
        }
        is Cylinder -> {
            val heights = face.extent.corners.map { surface.parameters(it).y }
            cylinder(surface, ParameterSpan(0.0, surface.periodU, heights.min(), heights.max()))
        }
        else -> listOf(face.extent)
    }.ifEmpty { listOf(face.extent) }

    private fun border(edge: Edge): (Aabb) -> Boolean {
        val pieces = (edge.curve as? IntersectionCurve)?.pieceBoxes(edge.start, edge.end) ?: return edge.reaching(margin)
        if (pieces.isEmpty()) return edge.reaching(margin)
        val tree = BoxTree(pieces.map { it.second })
        return { box -> tree.hasOverlapping(box, margin) }
    }

    private fun spline(patch: SpanPatch): List<Aabb> {
        val box = patch.hull()
        val span = patch.span
        if (!meets(box) { face.rim.holds(Vec2(span.middleU, span.middleV)) }) return emptyList()
        val (u, v) = patch.netLengths()
        if (box.size.length <= width || !span.splits(u > v)) return listOf(box.grown(margin))
        val (left, right) = patch.halved(u > v)
        return spline(left) + spline(right)
    }

    private fun cylinder(surface: Cylinder, span: ParameterSpan): List<Aabb> {
        val mid = surface.point(Vec2(span.middleU, span.middleV))
        val u = (span.toU - span.fromU) * surface.radius
        val v = span.toV - span.fromV
        val box = Aabb(mid, mid).grown(hypot(u, v) / 2)
        if (!meets(box) { face.locate(mid, fit) != Containment.OUTSIDE }) return emptyList()
        if (box.size.length <= width || !span.splits(u > v)) return listOf(box.grown(margin))
        val (left, right) = span.halves(u > v)
        return cylinder(surface, left) + cylinder(surface, right)
    }

    // A connected patch that misses every trim stays on the same side of each loop as its middle.
    private inline fun meets(box: Aabb, inside: () -> Boolean): Boolean {
        stillWanted()
        return box.overlaps(face.extent, margin) && (face.edgeTree.overlapping(box, margin).any { borders[it](box) } || inside())
    }

    private fun ParameterSpan.splits(u: Boolean): Boolean = if (u) middleU > fromU && middleU < toU else middleV > fromV && middleV < toV
}
