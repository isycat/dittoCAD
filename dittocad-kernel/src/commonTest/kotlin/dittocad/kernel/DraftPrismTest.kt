package dittocad.kernel

import dittocad.kernel.construct.DraftMove
import dittocad.kernel.construct.DraftPrism
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DraftPrismTest {
    private val asked = Tolerance.DEFAULT
    private val stock = triangularPad()
    private val source = checkNotNull(stock.faceNamed(FaceName("pad.top")))
    private val neutral = Frame.fromZ(Vec3.ZERO, Vec3(sqrt(3.0) / 2.0, 0.0, 0.5))
    private val plane = DraftMove(setOf(source.name), PI / 60.0, neutral, asked).surfaceOf(source) as Plane

    private fun triangularPad(): Body {
        val a = Vec2(0.0, 0.0)
        val b = Vec2(0.0045, 0.037)
        val c = Vec2(0.0, 0.042)
        fun side(from: Vec2, mid: Vec2, to: Vec2): Segment {
            val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
            return Segment.CurveTo(to, BSplineCurve(2, knots, listOf(from, mid, to).map { Vec3(it.x, it.y, 0.0) }))
        }
        val outline = ProfileLoop.Path(a, listOf(side(a, Vec2(0.0025, 0.018), b), side(b, Vec2(0.0025, 0.040), c), Segment.LineTo(a)))
        val pad = Solids.extrude(Profile(outline), Frame(-Vec3.Z, Vec3.X, Vec3.Y), 1.0, "pad").orThrow()
        // The bottom edge sets the accuracy of the file, away from the face being drafted.
        val bottom = checkNotNull(pad.faceNamed(FaceName("pad.bottom")))
        val edge = bottom.edges.single { it.curve is Line }
        val loose = Edge(edge.curve, edge.start, edge.end - 0.0008, edge.startVertex, edge.endVertex)
        val replaced = pad.facesOn(edge).associateWith { face ->
            val uses = face.loops.single().coedges.map { if (it.edge === edge) Coedge(loose, it.forward) else it }
            listOf(face.withLoops(listOf(Loop(uses))))
        }
        return carriedBody(pad, replaced, emptyList())
    }

    private fun raised(point: Vec3): Vec3 = point - Vec3.Z * (plane.signedDistance(point) / plane.frame.z.z)

    private fun raisedRim(edge: Edge, from: Vertex, to: Vertex): Edge {
        val curve = edge.curve as BSplineCurve
        return Edge(curve.copy(points = curve.points.map(::raised)), edge.start, edge.end, from, to)
    }

    private fun side(index: Int, rim: Edge, lift: Double, loop: Loop): Face {
        val curve = rim.curve as BSplineCurve
        val poles = curve.points.map { listOf(it, it + Vec3.Z * lift) }
        val surface = BSplineSurface(curve.degree, 1, curve.knots, listOf(0.0, 0.0, 1.0, 1.0), poles)
        return Face(surface, true, listOf(loop), FaceName("${source.name.value}.prism.side$index"))
    }

    // The top turns out about its straight edge. The two swept spline sides meet on one vertical line.
    private fun drafted(gap: Double): Body {
        val (left, right, hinge) = source.loops.single().coedges
        val apex = Vertex(raised(left.endVertex.position))
        val lift = apex.position.z
        val seam = Edge(Line(left.endVertex.position, Vec3.Z), 0.0, lift - gap, left.endVertex, apex)
        val upLeft = Coedge(raisedRim(left.edge, left.startVertex, apex), true)
        val upRight = Coedge(raisedRim(right.edge, apex, right.endVertex), true)
        val top = Face(plane, true, listOf(Loop(listOf(upLeft, upRight, hinge))), source.name)
        val first = side(0, left.edge, lift, Loop(listOf(left, Coedge(seam, true), upLeft.reversed())))
        val second = side(1, right.edge, lift, Loop(listOf(right, upRight.reversed(), Coedge(seam, false))))
        return carriedBody(stock, mapOf(source to listOf(top)), listOf(first, second))
    }

    @Test
    fun twoNewSplineSidesMeetAtTheRequestedAccuracyEvenWhenThePadHasALooseEdge() {
        val good = drafted(0.0)
        val bad = drafted(0.0005)
        val file = asked.over(stock)
        assertTrue(file.linear > 0.0005 && asked.linear < 0.0005)
        assertTrue(DraftPrism.sidesMeet(stock, good, source, asked))
        assertTrue(DraftPrism.sidesMeet(stock, bad, source, file))
        assertFalse(DraftPrism.sidesMeet(stock, bad, source, asked))
    }

    @Test
    fun onlyTheNewSidesAreChecked() {
        val bad = drafted(0.0005)
        fun reads(count: Int): Long {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (2.0 * it), "far$it").faces }
            val from = Body(stock.faces + others)
            val made = Body(bad.faces + others)
            val before = MoveWork.edgesRead
            assertFalse(DraftPrism.sidesMeet(from, made, source, asked))
            return MoveWork.edgesRead - before
        }
        val small = reads(10)
        assertTrue(small > 0)
        assertEquals(small, reads(1_000))
    }
}
