package dittocad.kernel

import dittocad.kernel.construct.DraftTrim
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withEdges
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DraftTrimTest {
    private val fit = Tolerance.DEFAULT
    private val gap = 1e-5
    private val base = box(1.0, 1.0, 1.0)
    private val side = base.edges.single { it.midpoint == Vec3(0.5, 0.0, 1.0) }
    private val corner = listOf(side.startVertex, side.endVertex).single { it.position == Vec3.Z }
    private val far = listOf(side.startVertex, side.endVertex).single { it !== corner }
    private val split = Vertex(Vec3(gap, 0.0, 1.0))
    private val along = Vec3.X + Vec3.Z
    private val curve = BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(Vec3.Z, Vec3.Z + along))
    private val rim = Edge(curve, 0.0, gap, corner, split)
    private val straight = Edge(Line(Vec3.Z, Vec3.X), gap, 1.0, split, far)

    // The fitted edge ends off its plane. The two actual planes meet at the split.
    private fun fitted(face: Face): Face {
        val surface = if (face in base.facesAt.getValue(corner) && side !in face.edges) {
            Plane(Frame.fromZ(Vec3.X * gap, (face.surface as Plane).frame.z))
        } else {
            face.surface
        }
        val loops = face.loops.map { loop ->
            Loop(
                loop.coedges.flatMap { use ->
                    when {
                        use.edge !== side -> listOf(use)
                        use.startVertex === corner -> listOf(Coedge(rim, true), Coedge(straight, true))
                        else -> listOf(Coedge(straight, false), Coedge(rim, false))
                    }
                },
            )
        }
        return Face(surface, face.forward, loops, face.name)
    }

    private val made = Body(base.faces.map(::fitted))
    private val cap = made.facesOn(rim).single { (it.surface as Plane).frame.z.z != 0.0 }
    private val trim = DraftTrim(made, made, cap, fit)

    private fun lifted(height: Double) = Plane(Frame(Vec3.Z * (1.0 + height), Vec3.X, Vec3.Y))

    @Test
    fun theFittedEdgeAndTheIntersectionKeepTheirOwnEnds() {
        val change = gap / 4
        val ends = assertNotNull(trim.on(lifted(change)))
        assertSame(curve, ends.curves.getValue(rim))
        assertEquals(0.0, ends.corners.getValue(split).distanceTo(Vec3(gap, 0.0, 1.0 + change)), fit.linear)
        assertEquals(0.0, ends.corners.getValue(corner).distanceTo(curve.point(change)), fit.linear)
    }

    private fun replaced(spline: BSplineCurve, at: Double): Body {
        val join = Vertex(Vec3(at, 0.0, 1.0))
        val moved = mapOf(
            rim to (Edge(spline, 0.0, at, corner, join) to false),
            straight to (Edge(straight.curve, at, 1.0, join, far) to false),
        )
        return Body(made.faces.map { it.withEdges(moved) })
    }

    @Test
    fun aDifferentSplineOrASplitBeyondLocalPrecisionFailsProof() {
        val sameLine = BSplineCurve(2, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), listOf(Vec3.Z, Vec3.Z + along * 0.5, Vec3.Z + along))
        assertTrue(trim.matches(made, replaced(curve, gap)))
        assertFalse(trim.matches(made, replaced(sameLine, gap)))
        val changed = DraftTrim(replaced(sameLine, gap), made, cap, fit)
        assertNull(changed.on(lifted(gap / 4)))
        val wider = replaced(curve, gap + 2 * fit.linear)
        assertFalse(trim.matches(made, wider))
        assertNotNull(trim.finished(made.faces.associateWith { listOf(it) }))
        val shifted = made.faces.zip(wider.faces).associate { (before, after) -> before to listOf(after) }
        assertNull(trim.finished(shifted))
    }

    @Test
    fun aTrimThatClosesOrCrossesItsSplitNeedsTheFullDraft() {
        assertNull(trim.on(lifted(gap)))
        assertNull(trim.on(lifted(gap * 2)))
    }
}
