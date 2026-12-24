package dittocad.kernel.boolean

import dittocad.kernel.exact.ExactVec
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face

internal fun sweptBoundary(wall: Face, neighbour: Face): SurfaceIntersection.Curves? {
    val sweep = wall.surface as? BSplineSurface ?: return null
    val patch = neighbour.surface as? BSplineSurface ?: return null
    if (sweep.degreeV != 1 || sweep.net.first().size != 2) return null
    if (sweep.weights != null || patch.weights != null) return null
    return sharedRail(wall, neighbour, sweep, patch)
}

private fun sharedRail(wall: Face, neighbour: Face, sweep: BSplineSurface, patch: BSplineSurface): SurfaceIntersection.Curves? {
    val shared = neighbour.edges.toSet()
    val edge = wall.edges.singleOrNull { it in shared } ?: return null
    val rail = edge.curve as? BSplineCurve ?: return null
    val complete = edge.start == rail.from && edge.end == rail.to && sweep.startsAt(rail)
    return if (complete && patch.separatedAt(rail, sweep)) SurfaceIntersection.Curves(listOf(rail)) else null
}

private fun BSplineSurface.separatedAt(rail: BSplineCurve, sweep: BSplineSurface): Boolean = when {
    hasBorder(rail) -> separates(sweep, net)
    hasBorder(rail, last = true) -> separates(sweep, net.asReversed())
    else -> false
}

private fun BSplineSurface.startsAt(rail: BSplineCurve): Boolean =
    rail.weights == null && degreeU == rail.degree && knotsU == rail.knots && net.indices.all { net[it].first() == rail.points[it] }

private fun BSplineSurface.hasBorder(rail: BSplineCurve, last: Boolean = false): Boolean {
    if (degreeV != rail.degree) return false
    val row = if (last) net.last() else net.first()
    val clamped = if (last) knotsU[net.size] == knotsU.last() else knotsU[degreeU] == knotsU.first()
    if (!clamped || row.size != rail.points.size) return false
    return (row == rail.points && knotsV == rail.knots) ||
        (row == rail.points.asReversed() && knotsV.indices.all { knotsV[it] == -rail.knots[knotsV.lastIndex - it] })
}

private fun separates(sweep: BSplineSurface, rows: List<List<Vec3>>): Boolean {
    val way = sweep.net.first().let { (a, b) -> ExactVec.of(b) - ExactVec.of(a) }
    return !way.isZero && sweep.net.all { (a, b) -> way.parallelTo(ExactVec.of(b) - ExactVec.of(a)) } &&
        separatedAlong(way, rows)
}

private fun separatedAlong(way: ExactVec, rows: List<List<Vec3>>): Boolean {
    val rail = rows.first().map { ExactVec.of(it) }
    val normals = rail.zipWithNext { a, b -> way cross (b - a) }.filterNot { it.isZero }
    val first = ExactVec.of(rows[1].first()) - rail.first()
    val side = normals.firstOrNull()?.let { (it dot first).signum } ?: return false
    if (side == 0 || normals.any { (it dot first).signum != side }) return false
    // Every projected secant lies between the extreme control directions in this open half-plane.
    val order = Comparator<ExactVec> { a, b -> (way dot (a cross b)).signum }
    val left = normals.minWith(order)
    val right = normals.maxWith(order)
    return (1 until rows.size).all { i ->
        rail.indices.all { j ->
            val step = ExactVec.of(rows[i][j]) - rail[j]
            (left dot step).signum == side && (right dot step).signum == side
        }
    }
}

private fun ExactVec.parallelTo(step: ExactVec): Boolean = (this cross step).isZero && (this dot step).signum > 0
