package dittocad.kernel.construct

import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.extendedTo
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withEdges
import kotlin.math.abs

internal class TangentRail(private val body: Body, private val fit: Tolerance) {
    private class Corner(val roll: Face, val end: Face, val wall: Face, val plate: Face, val section: Circle, val edge: Edge)

    private class Join(val patch: BSplineSurface, val rail: BSplineCurve, val next: BSplineCurve, val start: Vec3, val finish: Vec3)

    fun restored(original: Body, shut: Set<Face>): Body {
        val ends = shut.asSequence().flatMap { original.facesBeside(it) }.distinct().filter { face ->
            MoveWork.railNeighbours += 1
            face !in shut && face.surface is BSplineSurface
        }.mapNotNull { body.faceOfName(it.name) }.filter { it.edges.size == 3 }
        val replacements = ends.flatMap { end -> tried { opened(end, original) }.orEmpty() }.toList()
        if (replacements.isEmpty() || replacements.map { it.first }.distinct().size != replacements.size) return body
        return carriedBody(body, replacements.toMap(), emptyList())
    }

    private fun opened(end: Face, original: Body): List<Pair<Face, List<Face>>>? {
        val corner = cornerOf(end, original) ?: return null
        val join = join(corner) ?: return null
        val local = with(corner) { Body(listOf(roll, end, wall, plate)) }
        val flipped = EdgeFlips(local, listOf(corner.edge), { faces, _ ->
            val point = if (corner.roll in faces) join.start else join.finish
            point to point
        }, fit).result()
        val rebuilt = rebuilt(flipped, corner, join) ?: return null
        val wall = flipped.faceOfName(corner.wall.name) ?: return null
        return rebuilt + (corner.wall to listOf(wall))
    }

    /** The corner beside [end] where a wall newly meets the roll; null where [original] had them meet or the edge there can't be turned. */
    private fun cornerOf(end: Face, original: Body): Corner? {
        val seam = end.edges.singleOrNull { edge ->
            edge.curve is Circle && body.facesOn(edge).any { it !== end && it.surface is BSplineSurface }
        } ?: return null
        val roll = body.facesOn(seam).singleOrNull { it !== end } ?: return null
        val across = end.edges.singleOrNull { it.curve is BSplineCurve } ?: return null
        val wall = body.facesOn(across).singleOrNull { it.surface is Plane } ?: return null
        val corner = listOf(seam.startVertex, seam.endVertex).singleOrNull { wall in body.facesAt.getValue(it) } ?: return null
        val edge = body.edgesEnding(corner).singleOrNull { it !== seam && it !== across } ?: return null
        val met = listOf(edge to roll, across to wall).any { (at, face) -> original.facesOf[at].orEmpty().any { it.name == face.name } }
        if (met || !EdgeFlips.flippable(edge, body.facesOf, body.facesAt)) return null
        return plateAt(edge, corner, wall, roll)?.let { Corner(roll, end, wall, it, seam.curve as Circle, edge) }
    }

    private fun plateAt(edge: Edge, corner: Vertex, wall: Face, roll: Face): Face? {
        val other = if (edge.startVertex === corner) edge.endVertex else edge.startVertex
        return body.facesAt.getValue(other).singleOrNull { it !== wall && it !== roll }?.takeIf { it.surface is Plane }
    }

    private fun join(corner: Corner): Join? {
        val plane = corner.plate.surface as? Plane ?: return null
        val next = tangentBorder(corner.roll.surface as BSplineSurface, plane, fit) ?: return null
        val (wide, rail) = tangentPatch(corner.end.surface as BSplineSurface, plane, fit) ?: return null
        val start = listOf(rail.point(rail.from), rail.point(rail.to)).singleOrNull { p ->
            corner.section.point(corner.section.parameter(p)).distanceTo(p) <= fit.linear
        } ?: return null
        if (next.point(next.parameter(start)).distanceTo(start) > fit.linear) return null
        val finish = crossing(rail, corner.wall.surface as Plane) ?: return null
        val surface = carriedOn(wide, rail, start, start.distanceTo(finish)) ?: return null
        return if (tangentBorder(surface, plane, fit) == null) null else Join(surface, rail, next, start, finish)
    }

    // Carry the other end of the same polynomial by the contact length for the adjoining wall to trim.
    private fun carriedOn(wide: BSplineSurface, rail: BSplineCurve, start: Vec3, length: Double): BSplineSurface? {
        val far = if (rail.point(rail.from) == start) rail.to else rail.from
        val sign = if (far == rail.to) 1.0 else -1.0
        val at = far + sign * length / rail.derivative(far).length
        return if (at.isFinite()) extendedRows(wide.transposed(), at).transposed() else null
    }

    private fun crossing(rail: BSplineCurve, wall: Plane): Vec3? {
        val distances = rail.points.map { wall.signedDistance(it) }
        if (distances.zipWithNext().count { (x, y) -> x * y < 0.0 } != 1 || distances.any { abs(it) <= fit.linear }) return null
        return rail.point(monotoneRoot({ wall.signedDistance(rail.point(it)) }, rail.from, rail.to))
    }

    private fun rebuilt(flipped: Body, corner: Corner, join: Join): List<Pair<Face, List<Face>>>? {
        val end = flipped.faceOfName(corner.end.name) ?: return null
        val roll = flipped.faceOfName(corner.roll.name) ?: return null
        val plane = flipped.faceOfName(corner.plate.name) ?: return null
        val changed = listOf(end to join.rail, roll to join.next).associate { (side, curve) ->
            val edge = side.edges.singleOrNull { plane in flipped.facesOn(it) } ?: return null
            val a = edge.startVertex
            val b = edge.endVertex
            val x = curve.parameter(a.position)
            val y = curve.parameter(b.position)
            if (curve.point(x).distanceTo(a.position) > fit.linear || curve.point(y).distanceTo(b.position) > fit.linear) return null
            val fresh = if (x < y) Edge(curve, x, y, a, b) else Edge(curve, y, x, b, a)
            edge to (fresh to (x > y))
        }
        return listOf(end, roll, plane).map { face ->
            val made = face.withEdges(changed)
            val result = if (face === end) Face(join.patch, end.forward, made.loops, end.name, end.origins) else made
            (body.faceOfName(face.name) ?: return null) to listOf(result)
        }
    }
}

private fun tangentBorder(surface: BSplineSurface, plane: Plane, fit: Tolerance): BSplineCurve? {
    val column = listOf(0, surface.net.first().lastIndex).singleOrNull { i ->
        val j = if (i == 0) 1 else i - 1
        surface.net.all { row -> abs(plane.signedDistance(row[i])) <= fit.linear && abs(plane.signedDistance(row[j])) <= fit.linear }
    } ?: return null
    return BSplineCurve(surface.degreeU, surface.knotsU, surface.net.map { it[column] }, surface.weights?.map { it[column] })
}

// At a tangent plane the weighted signed distance along each quadratic row has the same double root.
internal fun tangentPatch(surface: BSplineSurface, plane: Plane, fit: Tolerance): Pair<BSplineSurface, BSplineCurve>? {
    if (surface.degreeV != 2 || surface.net.first().size != surface.degreeV + 1) return null
    val weights = surface.weights ?: return null
    val row = surface.net.first()
    val a = plane.signedDistance(row[0]) * weights.first()[0]
    val b = plane.signedDistance(row[1]) * weights.first()[1]
    val share = a / (a - b)
    if (!share.isFinite() || share in 0.0..1.0) return null
    val (from, to) = surface.spanV.let { it.start to it.endInclusive }
    val at = from + (to - from) * share
    if (!at.isFinite()) return null
    val wide = extendedRows(surface, at)
    return tangentBorder(wide, plane, fit)?.let { wide to it }
}

private fun extendedRows(surface: BSplineSurface, at: Double): BSplineSurface {
    val weights = requireNotNull(surface.weights)
    val curves = surface.net.mapIndexed { i, points ->
        BSplineCurve(surface.degreeV, surface.knotsV, points, weights[i]).extendedTo(at)
    }
    return surface.copy(knotsV = curves.first().knots, net = curves.map { it.points }, weights = curves.map { requireNotNull(it.weights) })
}
