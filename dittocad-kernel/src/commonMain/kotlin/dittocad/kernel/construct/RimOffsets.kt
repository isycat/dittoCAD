package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs

internal class RimOffsets(private val walls: Map<Face, BSplineSurface>, private val seams: Map<Edge, Plane>) {
    fun wall(face: Face): BSplineSurface? = walls[face]

    fun seam(edge: Edge, a: Face, b: Face, move: OffsetMove): Curve? {
        val plane = seams[edge] ?: return null
        if (a !in walls || b !in walls || move.distanceOf(a) != move.distanceOf(b)) return null
        val at = edge.midpoint
        val distance = move.distanceOf(a)
        val sum = a.normalAt(at) + b.normalAt(at)
        if (sum.length == 0.0) return null
        val centre = at + sum.normalized() * distance
        return branchNear(move.surfaceOf(a), plane, centre, edge.bounds.grown(abs(distance)))
    }
}

// Where mirrored walls become tangent at the opening their plane of reflection still cuts each offset across.
internal fun rimOffsets(body: Body, openings: List<Face>, thickness: Double, fit: Tolerance): RimOffsets? {
    val walls = mutableMapOf<Face, BSplineSurface>()
    val seams = mutableMapOf<Edge, Plane>()
    openings.forEach { opening ->
        val plane = opening.surface as? Plane ?: return@forEach
        val candidates = body.facesBeside(opening).mapNotNull { face ->
            val patch = face.surface as? BSplineSurface ?: return@mapNotNull null
            patch.continued(plane, thickness, fit)?.let { face to it }
        }.toMap()
        body.recordSeams(opening, candidates, fit, walls, seams)
    }
    return if (seams.isEmpty()) null else RimOffsets(walls, seams)
}

private fun Body.recordSeams(
    opening: Face,
    candidates: Map<Face, BSplineSurface>,
    fit: Tolerance,
    walls: MutableMap<Face, BSplineSurface>,
    seams: MutableMap<Edge, Plane>,
) {
    candidates.forEach { (face, patch) ->
        face.edges.forEach check@{ edge ->
            if (edge in seams) return@check
            val other = facesOn(edge).singleOrNull { it !== face } ?: return@check
            val next = candidates[other] ?: return@check
            val mirror = edge.reflection(face, other, opening, fit) ?: return@check
            if (!patch.mirrors(next, mirror, fit)) return@check
            seams[edge] = mirror
            walls[face] = patch
            walls[other] = next
        }
    }
}

private fun Edge.reflection(a: Face, b: Face, opening: Face, fit: Tolerance): Plane? {
    if (a.forward != b.forward) return null
    val rim = opening.surface as Plane
    val out = if (opening.forward) rim.frame.z else -rim.frame.z
    val at = midpoint
    val difference = a.normalAt(at) - b.normalAt(at)
    if (difference.length <= fit.angular) return null
    val smoothEnd = listOf(startVertex, endVertex).any {
        abs(rim.signedDistance(it.position)) <= fit.linear &&
            (a.normalAt(it.position) dot out) > fit.angular &&
            a.normalAt(it.position).distanceTo(b.normalAt(it.position)) <= fit.angular
    }
    return if (smoothEnd) Plane(Frame.fromZ(at, difference.normalized())) else null
}

private fun BSplineSurface.mirrors(other: BSplineSurface, plane: Plane, fit: Tolerance): Boolean {
    val mirror = Transform.reflection(plane.frame.origin, plane.frame.z)
    val opposite = other.net.reversed()
    val from = weights ?: return false
    val to = other.weights?.reversed() ?: return false
    return net.indices.all { i ->
        net[i].indices.all { j ->
            abs(from[i][j] - to[i][j]) <= fit.angular * minOf(from[i][j], to[i][j]) &&
                mirror.point(net[i][j]).distanceTo(opposite[i][j]) <= fit.linear
        }
    }
}

private fun BSplineSurface.continued(plane: Plane, thickness: Double, fit: Tolerance): BSplineSurface? {
    if (degreeU != 2 || degreeV != 1) return null
    val single = net.size == degreeU + 1 && net.first().size == degreeV + 1
    if (!single || knotsU.distinct().size != 2 || knotsV.distinct().size != 2) return null
    val height = plane.signedDistance(net.first().first())
    val parallel = net.all { (a, b) ->
        abs(plane.signedDistance(a) - height) <= fit.linear && abs(plane.signedDistance(b)) <= fit.linear
    }
    return if (parallel && abs(height) > fit.linear) extendRows(abs(height), thickness) else null
}

// Extend each weighted ruling a wall thickness past the opening, then carry the quadratic across both side edges.
private fun BSplineSurface.extendRows(height: Double, thickness: Double): BSplineSurface? {
    val w = weights ?: net.map { listOf(1.0, 1.0) }
    val scales = w.map { (a, b) -> height * a + thickness * (a - b) }
    if (scales.any { it <= 0.0 }) return null
    val extra = w.indices.maxOf { thickness * w[it].last() / scales[it] }
    val next = w.map { (a, b) -> listOf(a, b + (b - a) * extra) }
    if (next.any { it.last() <= 0.0 }) return null
    val points = net.mapIndexed { i, (a, b) -> listOf(a * w[i][0], b * (w[i][1] * (1.0 + extra)) - a * (w[i][0] * extra)) }
    val width = (points.first().last() / next.first().last()).distanceTo(points.last().last() / next.last().last())
    return if (width > 0.0) extendColumns(points, next, extra, thickness / width) else null
}

private fun BSplineSurface.extendColumns(
    points: List<List<Vec3>>,
    rows: List<List<Double>>,
    extra: Double,
    side: Double,
): BSplineSurface? {
    val left = -side
    val right = 1.0 + side
    val basis = listOf(left to left, left to right, right to right).map { (u, v) ->
        listOf((1.0 - u) * (1.0 - v), u * (1.0 - v) + v * (1.0 - u), u * v)
    }
    val w = basis.map { row -> rows.first().indices.map { j -> row.indices.sumOf { i -> row[i] * rows[i][j] } } }
    if (w.any { row -> row.any { it <= 0.0 } }) return null
    val grid = basis.mapIndexed { i, row ->
        points.first().indices.map { j -> row.indices.map { k -> points[k][j] * row[k] }.reduce { a, b -> a + b } / w[i][j] }
    }
    val du = (spanU.endInclusive - spanU.start) * side
    val dv = (spanV.endInclusive - spanV.start) * extra
    val u = knotsU.map { if (it == spanU.start) it - du else it + du }
    val v = knotsV.map { if (it == spanV.start) it else it + dv }
    return copy(knotsU = u, knotsV = v, net = grid, weights = w)
}
