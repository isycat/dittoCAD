package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.StrayWork
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** How far off the flat patch the edge's bump stands at its control point: its curve rises to a share of that. */
private const val BUMP = 3e-7

/** Points the edge's true furthest is found from, densely. */
private const val DENSE = 20_000

/**
 * A file's B-spline edge on a B-spline face that lies off the face a little past the resolution, furthest between the
 * points the face's rim is drawn through: the check gauges it as far off as it is, wherever those points fall, so the
 * same edge lengthened by a move is not found looser than the file's was (motor 10709's face 8, its edges with face 19).
 */
class StrayGaugedFurthestTest {
    @Test
    fun anEdgeIsGaugedAtItsFurthest() {
        val net = (0..3).map { i -> (0..3).map { j -> Vec3(10.0 * i, 10.0 * j, 0.0) } }
        val knots = List(4) { 0.0 } + List(4) { 1.0 }
        val patch = BSplineSurface(3, 3, knots, knots, net)
        val (a, b, c) = listOf(Vertex(Vec3(5.0, 5.0, 0.0)), Vertex(Vec3(25.0, 5.0, 0.0)), Vertex(Vec3(15.0, 25.0, 0.0)))
        // Along y = 5 with one control point raised: the bump peaks a ninth of the way along, where no point of the rim is drawn.
        val zs = listOf(0.0, BUMP, 0.0, 0.0, 0.0, 0.0, 0.0)
        val bumpKnots = List(4) { 0.0 } + listOf(0.25, 0.5, 0.75) + List(4) { 1.0 }
        val curve = BSplineCurve(3, bumpKnots, zs.indices.map { Vec3(5.0 + 20.0 * it / zs.lastIndex, 5.0, zs[it]) })
        val bumped = Edge(curve, 0.0, 1.0, a, b)
        val edges = listOf(
            bumped,
            Edge(Line(b.position, c.position - b.position), 0.0, (c.position - b.position).length, b, c),
            Edge(Line(c.position, a.position - c.position), 0.0, (a.position - c.position).length, c, a),
        )
        val face = Face(patch, true, listOf(Loop(edges.map { Coedge(it, true) })), FaceName("flat"))
        val furthest = (0..DENSE).maxOf { abs(curve.point(it.toDouble() / DENSE).z) }
        assertTrue(furthest > Tolerance.DEFAULT.linear, "the bump peaks at $furthest, within the resolution")
        val before = StrayWork.points
        val gauged = face.strays.getValue(bumped)
        val extra = StrayWork.points - before
        assertTrue(abs(gauged - furthest) <= furthest * 1e-3, "the edge lies $furthest off its face, gauged $gauged")
        assertTrue(extra <= MOST_EXTRA, "$extra points gauged besides those the rim is drawn through")
    }
}

/** Points gauged besides those the rim is drawn through, for each of the three edges: two to start a golden section, one each of its steps. */
private const val MOST_EXTRA = 3 * 16L
