package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

/**
 * [body] with [face] written as [filedLoosely] does, and each edge of it no line or conic written as a file writes
 * one: a B-spline through points of it.
 */
internal fun filedLoosely(body: Body, face: Face, sides: Pair<Surface, Surface>, loose: Double): Body {
    val written = face.edges.filter { it.curve !is Line && it.curve !is Circle && it.curve !is Ellipse }.associateWith { edge ->
        Edge(edge.curve.asSpline(edge.start, edge.end, Tolerance.DEFAULT.linear), edge.start, edge.end, edge.startVertex, edge.endVertex)
    }
    val relooped = { loop: Loop -> Loop(loop.coedges.map { Coedge(written[it.edge] ?: it.edge, it.forward) }) }
    val rewritten = { f: Face -> Face(f.surface, f.forward, f.loops.map(relooped), f.name) }
    return Body(body.faces.map { if (it === face) filedLoosely(rewritten(it), sides, loose) else rewritten(it) })
}

/**
 * [face], a round rolled along a [Pipe] between [sides], written as a file writes it: a polynomial B-spline, cubic
 * both ways, through [STATIONS] arcs across and [ACROSS] points of each, the arc's middle set [loose] further out, so
 * that the patch meets its sides a little off tangent and bends across them not quite as the round does.
 */
private fun filedLoosely(face: Face, sides: Pair<Surface, Surface>, loose: Double): Face {
    val pipe = face.surface as Pipe
    val ends = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.map { pipe.spine.parameter(it) }
    val (from, to) = ends.min() to ends.max()
    val acrossKnots = knotsThrough(ACROSS)
    val alongKnots = knotsThrough(STATIONS)
    val acrossBasis = basisThrough(acrossKnots, ACROSS)
    val alongBasis = basisThrough(alongKnots, STATIONS)
    val rows = (0 until STATIONS).map { i ->
        val points = pointsAcross(pipe, from + (to - from) * i / (STATIONS - 1), sides, loose)
        (0 until 3).map { c -> solved(acrossBasis, points.map { it[c] }) }
    }
    val columns = (0 until ACROSS).map { k -> (0 until 3).map { c -> solved(alongBasis, rows.map { it[c][k] }) } }
    val net = (0 until STATIONS).map { i -> columns.map { Vec3(it[0][i], it[1][i], it[2][i]) } }
    val surface = BSplineSurface(DEGREE, DEGREE, alongKnots, acrossKnots, net).transposed()
    val middle = face.edges.first().midpoint
    return Face(surface, (surface.normal(surface.parameters(middle)) dot face.normalAt(middle)) > 0.0, face.loops, face.name)
}

/** Clamped cubic knots for [count] points at even parameters, each inner knot the mean of three of them. */
private fun knotsThrough(count: Int): List<Double> {
    val at = (0 until count).map { it.toDouble() / (count - 1) }
    return List(DEGREE + 1) { 0.0 } + (1 until count - DEGREE).map { j -> (j until j + DEGREE).sumOf { at[it] } / DEGREE } +
        List(DEGREE + 1) { 1.0 }
}

/** Each basis function on [knots] at [count] even parameters, row by row. */
private fun basisThrough(knots: List<Double>, count: Int): List<List<Double>> =
    (0 until count).map { it.toDouble() / (count - 1) }.map { u -> (0 until count).map { basisAt(knots, it, DEGREE, u) } }

/**
 * [ACROSS] points evenly round the arc across [pipe] at [t] from one of [sides] to the other, its middle [loose] further
 * out. The pipe is a ball of its radius rolled between [sides], its centre that far from each: a blend that eases out
 * to nothing along an edge, its centre coming down onto the edge, is no such round and is refused, saying so.
 */
private fun pointsAcross(pipe: Pipe, t: Double, sides: Pair<Surface, Surface>, loose: Double): List<List<Double>> {
    val centre = pipe.spine.point(t)
    val off = sides.toList().map { abs(abs(it.signedDistance(centre)) - pipe.radius) }
    require(off.all { it <= ROLLED }) {
        "the pipe at $t is no ball of radius ${pipe.radius} rolled between its sides: its centre is off them by $off"
    }
    val (a, b) = sides.toList().map { side -> (side.gradient(centre).normalized() * -side.signedDistance(centre)).normalized() }
    val angle = acos((a dot b).coerceIn(-1.0, 1.0))
    val up = (b - a * (a dot b)).normalized()
    return (0 until ACROSS).map { k ->
        val turn = angle * k / (ACROSS - 1)
        val p = centre + (a * cos(turn) + up * sin(turn)) * (pipe.radius + loose * sin(turn / angle * PI))
        listOf(p.x, p.y, p.z)
    }
}

/** The [i]th B-spline basis function of [degree] on [knots] at [u], the last span closed at its end. */
private fun basisAt(knots: List<Double>, i: Int, degree: Int, u: Double): Double {
    if (degree == 0) {
        val last = u == knots.last() && knots[i + 1] == knots.last() && knots[i] < knots[i + 1]
        return if ((u >= knots[i] && u < knots[i + 1]) || last) 1.0 else 0.0
    }
    val left = (knots[i + degree] - knots[i]).let { if (it == 0.0) 0.0 else (u - knots[i]) / it * basisAt(knots, i, degree - 1, u) }
    val right = (knots[i + degree + 1] - knots[i + 1]).let {
        if (it == 0.0) 0.0 else (knots[i + degree + 1] - u) / it * basisAt(knots, i + 1, degree - 1, u)
    }
    return left + right
}

/** The x that [matrix] times x makes [rhs], by elimination with the largest pivot. */
private fun solved(matrix: List<List<Double>>, rhs: List<Double>): List<Double> {
    val rows = matrix.indices.map { (matrix[it] + rhs[it]).toMutableList() }.toMutableList()
    for (col in matrix.indices) {
        val pivot = (col until rows.size).maxBy { abs(rows[it][col]) }
        rows[col] = rows[pivot].also { rows[pivot] = rows[col] }
        for (r in rows.indices.filter { it != col }) {
            val f = rows[r][col] / rows[col][col]
            for (c in col..matrix.size) rows[r][c] -= f * rows[col][c]
        }
    }
    return rows.indices.map { rows[it][matrix.size] / rows[it][it] }
}

private const val STATIONS = 9

// How far a rolled ball's centre may lie from its radius off each side, in millimetres.
private const val ROLLED = 1e-6
private const val DEGREE = 3
private const val ACROSS = 5
