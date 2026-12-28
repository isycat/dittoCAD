package dittocad.kernel.boolean

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Basis
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Meet
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

internal class TangentCaps(
    private val splits: Map<Edge, Map<Vertex, Double>>,
    private val own: Tolerance,
    private val tolerance: Tolerance,
) {
    private val fitted = mutableMapOf<Pair<Face, Face>, BSplineSurface?>()

    fun atRounding(face: Face, other: Face): Boolean {
        if (own.linear >= tolerance.linear) return false
        val (round, tube) = if (face.surface is Torus) face to other else other to face
        if (round.surface !is Torus || (tube.surface as? BSplineSurface)?.periodU == null) return false
        return round.edges.any { edge ->
            edge.curve is Circle && splits[edge].orEmpty().keys.count { onBoth(it, round, tube) } >= 2
        }
    }

    private fun onBoth(vertex: Vertex, first: Face, second: Face): Boolean =
        abs(first.surface.signedDistance(vertex.position)) <= own.linear &&
            abs(second.surface.signedDistance(vertex.position)) <= own.linear

    fun trace(face: Face, other: Face, ask: Meet): Meet? = sheet(face, other)?.let {
        if (face.surface is Cylinder) ask.copy(b = it) else ask.copy(a = it)
    }

    fun sheet(face: Face, other: Face): BSplineSurface? {
        if (own.linear >= tolerance.linear || (face.surface !is Cylinder && other.surface !is Cylinder)) return null
        val (wall, tube) = if (face.surface is Cylinder) face to other else other to face
        val spline = tube.surface as? BSplineSurface ?: return null
        if (spline.seam == null) return null
        val pair = wall to tube
        if (pair !in fitted) fitted[pair] = fit(wall, tube, spline)
        return fitted[pair]
    }

    private fun fit(wall: Face, tube: Face, spline: BSplineSurface): BSplineSurface? {
        val seam = tube.edges.firstOrNull { it.curve == spline.seam } ?: return null
        val rims = wall.edges.filter { it.curve is Circle }.flatMap { splits[it].orEmpty().keys }
            .filter { onBoth(it, wall, tube) }.map { spline.parameters(it.position).y }
        // The seam already uses the sheet's V parameter, even where the wall runs past both caps.
        val crossings = rims + splits[seam].orEmpty().mapNotNull { (vertex, at) ->
            at.takeIf {
                seam.curve.point(at).distanceTo(vertex.position) <= own.linear &&
                    abs(wall.surface.signedDistance(vertex.position)) <= own.linear
            }
        }
        if (crossings.isEmpty()) return null
        return listOf(seam.startVertex, seam.endVertex).fold(spline) { sheet, vertex ->
            val corner = vertex.position
            val start = corner.distanceTo(sheet.net.first().first()) < corner.distanceTo(sheet.net.first().last())
            val pole = if (start) sheet.net.first().first() else sheet.net.first().last()
            val shift = corner - pole
            when {
                wall.surface.signedDistance(pole) >= -own.linear || shift.length > tolerance.linear -> sheet
                !tangentAt(wall, tube, vertex) -> sheet
                else -> sheet.toCorner(shift, start, crossings)
            }
        }.takeUnless { it === spline }
    }

    private fun tangentAt(wall: Face, tube: Face, vertex: Vertex): Boolean {
        if (abs(wall.surface.signedDistance(vertex.position)) > own.linear) return false
        val normal = wall.surface.normal(wall.surface.parameters(vertex.position))
        return tube.edges.any { edge ->
            edge.curve is Circle && (edge.startVertex === vertex || edge.endVertex === vertex) &&
                abs(edge.curve.derivative(edge.parameterOf(vertex.position)).normalized() dot normal) <= own.angular
        }
    }
}

// One inserted knot confines the cap correction to the first crossing. Its basis weight stays between zero and one.
private fun BSplineSurface.toCorner(shift: Vec3, start: Boolean, crossings: List<Double>): BSplineSurface {
    val end = if (start) 0 else net.first().lastIndex + 1
    val knots = if (start) knotsV else knotsV.asReversed()
    val from = knots[degreeV]
    val to = knots[degreeV + 1]
    if (knots.first() != from) return this
    val stop = crossings.filter { it > minOf(from, to) && it < maxOf(from, to) }.minByOrNull { abs(it - from) } ?: return this
    val shares = Basis(degreeV, knotsV).inserting(stop)
    val points = net.mapIndexed { row, line ->
        val w = weights?.get(row)
        shares.mapIndexed { i, share ->
            when {
                i == end -> (if (start) line.first() else line.last()) + shift
                share == 1.0 -> line[i]
                share == 0.0 -> line[i - 1]
                else -> {
                    val left = (1.0 - share) * (w?.get(i - 1) ?: 1.0)
                    val right = share * (w?.get(i) ?: 1.0)
                    (line[i - 1] * left + line[i] * right) / (left + right)
                }
            }
        }
    }
    val raised = weights?.map { line ->
        shares.mapIndexed { i, share -> (line.getOrNull(i - 1) ?: 0.0) * (1.0 - share) + (line.getOrNull(i) ?: 0.0) * share }
    }
    val index = if (start) degreeV + 1 else knotsV.lastIndex - degreeV
    return copy(knotsV = knotsV.take(index) + stop + knotsV.drop(index), net = points, weights = raised)
}
