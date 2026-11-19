package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Two B-spline bands of a turned body meeting smoothly round a closed edge a file wrote as a B-spline, as the two
 * pieces of a key ring's wire meet: moved alone, either band takes the other with it round that edge. The edge carried
 * with the moved band runs on past its ends, back to where the band beside stayed, so that curve closes nowhere; the
 * edge is the span of it it had, which still runs from its corner round to it.
 */
class ClosedSplineSeamBetweenBandsMoveTest {
    @Test
    fun eachBandMovesAcrossTheSplineSeam() {
        val body = bands()
        val seam = seamOf(body)
        assertTrue(seam.curve is BSplineCurve && seam.isClosed, "the bands meet round a closed B-spline edge")
        val curve = seam.curve as BSplineCurve
        assertTrue(curve.point(curve.from).distanceTo(curve.point(curve.to)) > RADIUS, "the edge's curve runs on past its ends")
        body.faces.filter { it.surface is BSplineSurface }.forEach { band ->
            listOf(MOVE, -MOVE).forEach { by ->
                val moved = Shells.moveFace(body, band.name, by).orThrow()
                val grown = checkedProperties(moved).volume - checkedProperties(body).volume
                assertTrue(grown * by > 0.0, "${band.name} moved $by: volume grew by $grown")
                assertTrue(BodyCheck.findings(moved).isEmpty(), "${band.name} moved $by: ${BodyCheck.findings(moved)}")
            }
        }
    }

    /** The edge where the two bands meet. */
    private fun seamOf(body: Body): Edge {
        val (a, b) = body.faces.filter { it.surface is BSplineSurface }
        return a.edges.single { it in b.edges && smoothAlong(it, a, b, Tolerance.DEFAULT) }
    }

    /**
     * A body turned from a profile whose side is two cubic bands meeting smoothly, the edge where they meet written
     * again as a B-spline that runs a quarter turn on past both its ends, as a key ring's file writes it: in few pieces,
     * as a file writes a seam, here the circle's quarters exactly.
     */
    private fun bands(): Body {
        val (foot, middle, top) = listOf(Vec2(RADIUS, 0.0), Vec2(RADIUS + BULGE, HEIGHT / 2), Vec2(RADIUS, HEIGHT))
        val up = Vec2(0.0, REACH)
        val band = { from: Vec2, to: Vec2, leaving: Vec2, arriving: Vec2 ->
            BSplineCurve(3, KNOTS, listOf(from, from + leaving, to - arriving, to).map { Vec3(it.x, it.y, 0.0) })
        }
        val outline = listOf(
            Segment.LineTo(foot),
            Segment.CurveTo(middle, band(foot, middle, Vec2(BULGE, REACH), up)),
            Segment.CurveTo(top, band(middle, top, up, Vec2(-BULGE, REACH))),
            Segment.LineTo(Vec2(0.0, HEIGHT)),
            Segment.LineTo(Vec2(0.0, 0.0)),
        )
        val turned = Solids.revolve(
            Profile(ProfileLoop.Path(Vec2(0.0, 0.0), outline)),
            Frame.WORLD,
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "bands",
        ).orThrow()
        val seam = seamOf(turned)
        val spline = seam.curve.asSpline(seam.start - PAST, seam.end + PAST, FIT)
        val written = Edge(spline, seam.start, seam.end, seam.startVertex, seam.endVertex)
        return Body(
            turned.faces.map { face ->
                face.withLoops(
                    face.loops.map { loop ->
                        Loop(
                            loop.coedges.map { if (it.edge === seam) Coedge(written, it.forward) else it },
                        )
                    },
                )
            },
        )
    }

    private companion object {
        const val RADIUS = 9.0
        const val BULGE = 2.0
        const val HEIGHT = 12.0
        const val REACH = 3.0
        const val MOVE = 0.05
        const val FIT = 1e-9
        const val PAST = PI / 2
        val KNOTS = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
    }
}
