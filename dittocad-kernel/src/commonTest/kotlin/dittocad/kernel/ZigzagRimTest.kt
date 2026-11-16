package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertTrue

private const val TEETH = 600
private const val SIDE = 10.0

/** Far more evaluations of the edge than its 16 384 gauged pieces and the check's own need, and far fewer than a million. */
private const val MOST_EVALUATIONS = 400_000L

/**
 * A rim a file writes as a B-spline of hundreds of control points running back and forth across a bore: every turn bends without bound over a sliver of its length, and the face's rim,
 * gauged in pieces as many as its bends ask for, asked for 120 million and ran out of memory. It is gauged in no more
 * pieces than an edge is drawn in.
 */
class ZigzagRimTest {
    private fun line(from: Vertex, to: Vertex): Edge =
        (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }

    @Test
    fun aRimRunningBackAndForthIsGaugedInFewPieces() {
        val (a, b) = Vertex(Vec3.ZERO) to Vertex(Vec3(SIDE, 0.0, 0.0))
        val (c, d) = Vertex(Vec3(SIDE, SIDE, 0.0)) to Vertex(Vec3(0.0, SIDE, 0.0))
        val points = listOf(a.position) + (1 until TEETH).map { Vec3(SIDE * it / TEETH, if (it % 2 == 0) 0.4 else -0.4, 0.0) } + b.position
        val knots = List(4) { 0.0 } + (1 until points.size - 3).map { it.toDouble() } + List(4) { (points.size - 3).toDouble() }
        val teeth = BSplineCurve(3, knots, points)
        val flat = BSplineSurface(
            1,
            1,
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(
                listOf(Vec3(-1.0, -1.0, 0.0), Vec3(-1.0, SIDE + 1, 0.0)),
                listOf(Vec3(SIDE + 1, -1.0, 0.0), Vec3(SIDE + 1, SIDE + 1, 0.0)),
            ),
        )
        val loop =
            Loop(
                listOf(
                    Coedge(Edge(teeth, teeth.from, teeth.to, a, b), true),
                    Coedge(line(b, c), true),
                    Coedge(line(c, d), true),
                    Coedge(line(d, a), true),
                ),
            )
        val face = Face(flat, true, listOf(loop), FaceName("teeth"))
        val before = teeth.evaluations
        BodyCheck.findings(Body(listOf(face)))
        val asked = teeth.evaluations - before
        assertTrue(asked <= MOST_EVALUATIONS, "the rim asked $asked evaluations of its teeth")
    }
}
