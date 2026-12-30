package dittocad.kernel.boolean

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.AXES
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.apartAlong
import dittocad.kernel.topology.apartAtRuling
import dittocad.kernel.topology.closelyBoxed
import kotlin.math.abs

/**
 * The faces of one solid that edges of the other are split at, worked on at [tolerance] where the work was asked at
 * [own], and which of them those edges pass through.
 */
internal class Passages(
    private val edgeFaces: Map<Edge, List<Face>>,
    private val own: Tolerance,
    private val tolerance: Tolerance,
    private val fit: Double,
) {
    /** Each face with the faces of the other solid its edges are split at, and those edges. */
    private val splitAt = LinkedHashMap<Pair<Face, Face>, LinkedHashSet<Edge>>()

    private val pending = LinkedHashMap<Pair<Edge, Face>, MutableSet<Vertex>>()
    private val chords = LinkedHashMap<Pair<Face, Face>, MutableSet<Set<Vertex>>>()

    // A plane just inside a cylinder cuts two generators even where a file's fit spans the depth between them.
    fun chord(edge: Edge, face: Face): List<Double>? {
        if (own.linear >= tolerance.linear) return null
        val line = edge.curve as? Line ?: return null
        val cylinder = face.surface as? Cylinder ?: return null
        val sides = edgeFaces[edge].orEmpty()
        if (sides.none { across(it, cylinder) }) return null
        val roots = curveSurfaceContact(line, edge.start, edge.end, cylinder, own).parameters
        if (roots.size != 2 || line.point(roots.first()).distanceTo(line.point(roots.last())) <= 2 * tolerance.linear) return null
        pending[edge to face] = linkedSetOf()
        return roots
    }

    private fun across(side: Face, cylinder: Cylinder): Boolean {
        val plane = side.surface as? Plane ?: return false
        if (abs(plane.frame.z dot cylinder.frame.z) > tolerance.angular) return false
        val distance = abs(plane.signedDistance(cylinder.frame.origin))
        val span = cylinder.radius * cylinder.radius - distance * distance
        return cylinder.radius - distance > own.linear && span > tolerance.linear * tolerance.linear
    }

    fun between(face: Face, other: Face, start: Vertex, end: Vertex): Boolean {
        if (chords.isEmpty()) return false
        val spans = chords[face to other] ?: chords[other to face] ?: return false
        return setOf(start, end) in spans
    }

    private fun record(edge: Edge, face: Face, vertex: Vertex) {
        if (pending.isEmpty()) return
        val ends = pending[edge to face] ?: return
        if (abs(face.surface.signedDistance(vertex.position)) > own.linear) return
        ends += vertex
        if (ends.size == 2) {
            edgeFaces[edge].orEmpty().forEach { chords.getOrPut(it to face) { linkedSetOf() } += ends }
            pending.remove(edge to face)
        }
    }

    /** Whether [edge] is among the edges [split] where it meets [face]: noted if so. */
    fun noted(split: List<Edge>, edge: Edge, face: Face, vertex: Vertex): Boolean {
        val there = split.any { it === edge }
        if (there && own.linear < tolerance.linear) {
            record(edge, face, vertex)
            edgeFaces[edge].orEmpty().forEach { splitAt.getOrPut(it to face) { LinkedHashSet() } += edge }
        }
        return there
    }

    /** Whether the two faces lie either side of a plane ([reachApart]), neither passing through the other even [barely]. */
    fun apart(face: Face, other: Face): Boolean = reachApart(face, other, tolerance, fit) && !passes(face, other)

    /**
     * Whether one of the two faces passes through the other by no more than the tolerance. A drill's bottom passed the
     * end of a rounded wall by under a micron: at one end of that edge the crossing was the wall's corner, at the other it
     * lay just past the tolerance from it, and with the two faces taken for apart ([reachApart]) the cuts across the
     * bottom ended inside it. Where two such faces meet is to be sought as finely as the work was asked.
     */
    fun barely(face: Face, other: Face): Boolean = passes(face, other) && reachApart(face, other, tolerance, fit)

    /** A crossing either runs through once or bounds a chord with two distinct ends. */
    private fun passes(face: Face, other: Face): Boolean = listOf(face to other, other to face).any { pair ->
        pair in chords || splitAt[pair].orEmpty().any { endsEitherSide(it, pair.second) }
    }

    private fun endsEitherSide(edge: Edge, face: Face): Boolean =
        face.surface.signedDistance(edge.startVertex.position) * face.surface.signedDistance(edge.endVertex.position) < 0.0
}

/**
 * Whether the two faces lie either side of a plane, each reaching away from it, and so share no more than points of
 * it: there each lies at its own farthest, on its boundary or touching the plane, so neither passes through the other
 * by more than the [tolerance] and neither is cut. Their surfaces may meet beyond the faces all the same, and in no
 * simple curve: two fillets that touch at one point lie on a cylinder and a torus that share a whole circle, or on a
 * cylinder and a pipe whose end ball is the cylinder's. The plane is square to an axis, or, where the surfaces would be
 * traced, to an axis of either face: of its cylinder, cone or torus, or of a circle or ellipse it ends on, where two
 * fillets that meet along a slanted rim part, or where a fillet's straight piece runs on into its arc along a slanted
 * edge. Only faces whose reach along an axis is their own ([closelyBoxed]) are told apart so.
 */
internal fun reachApart(face: Face, other: Face, tolerance: Tolerance, fit: Double): Boolean {
    if (sameSurface(face, other, tolerance, fit)) return false
    if (oneSideOfPlane(face.surface, other.surface, tolerance)) return true
    if (!face.closelyBoxed || !other.closelyBoxed) {
        return face.apartAtRuling(other, tolerance.linear) || other.apartAtRuling(face, tolerance.linear)
    }
    val (a, b) = face.extent to other.extent
    val tol = tolerance.linear
    val square = apart(a.minX, a.maxX, b.minX, b.maxX, tol) ||
        apart(a.minY, a.maxY, b.minY, b.maxY, tol) ||
        apart(a.minZ, a.maxZ, b.minZ, b.maxZ, tol)
    // Two curved faces are traced too, as a fillet's cylinder and the torus of the arc it runs on into, which share
    // the section where they join and meet beyond it in curves through that section's sides.
    val traced = face.surface.isSearched || other.surface.isSearched || (face.surface !is Plane && other.surface !is Plane)
    if (square || !traced) return square
    return (axesOf(face, tolerance) + axesOf(other, tolerance)).any { axis -> face.apartAlong(other, axis, tol) == true }
}

/** Whether two spans along an axis share no more than a point, each reaching away from it. */
private fun apart(aLow: Double, aHigh: Double, bLow: Double, bHigh: Double, tol: Double): Boolean =
    minOf(aHigh, bHigh) - maxOf(aLow, bLow) <= tol && aHigh - aLow > tol && bHigh - bLow > tol

/** The axes of [face]'s surface and of the circles and ellipses it ends on, other than the three a box is square to. */
private fun axesOf(face: Face, tolerance: Tolerance): List<Vec3> {
    val kept = ArrayList<Vec3>()
    fun addIfDistinct(axis: Vec3) {
        if (AXES.none { (it cross axis).length <= tolerance.angular } && kept.none { (it cross axis).length <= tolerance.angular }) {
            kept += axis
        }
    }
    when (val shape = face.surface) {
        is Cylinder -> addIfDistinct(shape.frame.z)
        is Cone -> addIfDistinct(shape.frame.z)
        is Torus -> addIfDistinct(shape.frame.z)
        else -> Unit
    }
    for (edge in face.edges) {
        when (val curve = edge.curve) {
            is Circle -> addIfDistinct(curve.frame.z)
            is Ellipse -> addIfDistinct(curve.frame.z)
            else -> Unit
        }
    }
    return kept
}

/**
 * Whether one of [a] and [b] is a plane and the other a positive-weight B-spline lying wholly on one side of that plane
 * with no two-dimensional flat patch in it: checked first by the control net's convex hull, then in closed form where
 * the spline is quadratic along one parameter and linear along the other.
 */
private fun oneSideOfPlane(a: Surface, b: Surface, tolerance: Tolerance): Boolean {
    val (spline, plane) = when {
        a is BSplineSurface && b is Plane -> a to b
        b is BSplineSurface && a is Plane -> b to a
        else -> return false
    }
    if (spline.weights?.any { row -> row.any { it <= 0.0 } } == true) return false
    val linear = tolerance.linear
    return netOneSide(spline, plane, linear) ?: when {
        spline.weights != null -> false
        spline.degreeU <= 2 && spline.degreeV == 1 -> ruledQuadraticOneSide(spline, plane, linear, alongU = true)
        spline.degreeU == 1 && spline.degreeV <= 2 -> ruledQuadraticOneSide(spline, plane, linear, alongU = false)
        else -> false
    }
}

private fun netOneSide(spline: BSplineSurface, plane: Plane, linear: Double): Boolean? {
    val net = spline.net
    var minDist = Double.POSITIVE_INFINITY
    var maxDist = Double.NEGATIVE_INFINITY
    for (row in net) {
        for (point in row) {
            val d = plane.signedDistance(point)
            if (d < minDist) minDist = d
            if (d > maxDist) maxDist = d
            if (minDist < -linear && maxDist > linear) return null
        }
    }
    if (!isOneSide(minDist, maxDist, linear)) return null
    val numRows = net.size
    val numCols = net[0].size
    val flat = DoubleArray(numRows * numCols)
    for (r in 0 until numRows) {
        val row = net[r]
        val base = r * numCols
        for (c in 0 until numCols) flat[base + c] = plane.signedDistance(row[c])
    }
    return !hasFlatPatch(spline, flat, linear)
}

private fun hasFlatPatch(spline: BSplineSurface, flat: DoubleArray, linear: Double): Boolean {
    val numRows = spline.net.size
    val numCols = spline.net[0].size
    val rows = spline.degreeU + 1
    val cols = spline.degreeV + 1
    return (0..numRows - rows).any { r ->
        (0..numCols - cols).any { c ->
            (r until r + rows).all { i -> (c until c + cols).all { j -> abs(flat[i * numCols + j]) <= linear } }
        }
    }
}

private fun isOneSide(min: Double, max: Double, linear: Double): Boolean {
    val above = min >= -linear && max > linear
    val below = max <= linear && min < -linear
    return above || below
}

private fun ruledQuadraticOneSide(spline: BSplineSurface, plane: Plane, linear: Double, alongU: Boolean): Boolean {
    val quadKnots = (if (alongU) spline.knotsU else spline.knotsV).distinct()
    val linKnots = (if (alongU) spline.knotsV else spline.knotsU).distinct()
    val eval = { q: Double, l: Double ->
        plane.signedDistance(spline.point(if (alongU) Vec2(q, l) else Vec2(l, q)))
    }
    val spanExtrema = { q0: Double, q1: Double, l: Double ->
        val y0 = eval(q0, l)
        val ym = eval((q0 + q1) / 2, l)
        val y1 = eval(q1, l)
        val a = 2 * y0 - 4 * ym + 2 * y1
        val b = -3 * y0 + 4 * ym - y1
        val apex = if (abs(a) > 0.0) (-b / (2 * a)).takeIf { it > 0.0 && it < 1.0 }?.let { s -> a * s * s + b * s + y0 } else null
        listOfNotNull(y0, ym, y1, apex)
    }
    val flatPatch = quadKnots.zipWithNext().any { (q0, q1) ->
        linKnots.zipWithNext().any { (l0, l1) ->
            (spanExtrema(q0, q1, l0) + spanExtrema(q0, q1, l1)).all { abs(it) <= linear }
        }
    }
    if (flatPatch) return false
    val extrema = quadKnots.zipWithNext().flatMap { (q0, q1) -> linKnots.flatMap { l -> spanExtrema(q0, q1, l) } }
    return isOneSide(extrema.min(), extrema.max(), linear)
}
