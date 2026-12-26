package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.clamped
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

/** What the whole of a B-spline [surface] sweeps, carried [by] to its side where [up] says its normal points. */
internal class SplineSweep(surface: BSplineSurface, private val by: Vec3, private val up: Boolean, private val name: String) {
    private val floor = surface.clamped()
    private val roof = floor.copy(net = floor.net.map { row -> row.map { it + by } })
    private val low = corners(floor)
    private val high = corners(roof)
    private val risers = low.zip(high) { from, to -> Edge(Line(from.position, by.normalized()), 0.0, by.length, from, to) }

    fun body(): Body {
        val (beneath, above) = border(floor, low) to border(roof, high)
        val walls = beneath.indices.map { side(beneath[it], above[it], it) }
        return Body(listOf(face(floor, !up, beneath, "floor"), face(roof, up, above, "roof")) + walls)
    }

    private fun corners(of: BSplineSurface) =
        listOf(of.net.first().first(), of.net.last().first(), of.net.last().last(), of.net.first().last()).map(::Vertex)

    /** The border of [of], the way round its normal. */
    private fun border(of: BSplineSurface, at: List<Vertex>): List<Coedge> {
        val across = of.transposed()
        val rows = listOf(
            BSplineCurve(of.degreeU, of.knotsU, across.net.first(), across.weights?.first()),
            BSplineCurve(of.degreeV, of.knotsV, of.net.last(), of.weights?.last()),
            BSplineCurve(of.degreeU, of.knotsU, across.net.last(), across.weights?.last()),
            BSplineCurve(of.degreeV, of.knotsV, of.net.first(), of.weights?.first()),
        )
        return rows.mapIndexed { i, row ->
            val (here, next) = at[i] to at[(i + 1) % at.size]
            val along = i < rows.size / 2
            val (from, to) = if (along) here to next else next to here
            Coedge(Edge(row, row.knots.first(), row.knots.last(), from, to), along)
        }
    }

    private fun side(beneath: Coedge, above: Coedge, at: Int): Face {
        val (row, lifted) = beneath.edge to above.edge
        val curve = row.curve as BSplineCurve
        val net = curve.points.map { listOf(it, it + by) }
        val surface = BSplineSurface(curve.degree, 1, curve.knots, listOf(0.0, 0.0, 1.0, 1.0), net, curve.weights?.map { listOf(it, it) })
        val (start, end) = risers[at] to risers[(at + 1) % risers.size]
        val (first, last) = if (beneath.forward) start to end else end to start
        val uses = listOf(Coedge(row, true), Coedge(last, true), Coedge(lifted, false), Coedge(first, false))
        return face(surface, beneath.forward == up, uses, "side$at")
    }

    private fun face(surface: BSplineSurface, forward: Boolean, border: List<Coedge>, part: String): Face {
        val loop = Loop(border)
        return Face(surface, forward, listOf(if (forward) loop else loop.reversed()), FaceName("$name.$part"))
    }
}
