package dittocad.kernel

import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TouchingCorners
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OffsetEndTest {
    private val fit = Tolerance.DEFAULT
    private val inset = 0.5

    private fun bar(): Pair<Body, Edge> {
        val start = Vec2(2.0, 0.0)
        val sides = listOf(
            Segment.ArcTo(Vec2(0.0, 2.0), Vec2(0.0, 0.0), true),
            Segment.ArcTo(Vec2(-1.0, 1.0), Vec2(0.0, 1.0), true),
            Segment.LineTo(Vec2(-1.0, 0.0)),
            Segment.LineTo(start),
        )
        val solid = Solids.extrude(Profile(ProfileLoop.Path(start, sides)), Frame.WORLD, 4.0, "bar").orThrow()
        val rail = solid.edges.single { edge -> solid.facesOn(edge).all { it.surface is Cylinder } }
        val from = rail.startVertex
        val to = rail.endVertex
        val curve = BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(from.position, to.position))
        val seam = Edge(curve, 0.0, 1.0, from, to)
        val faces = solid.faces.map { face ->
            val loops = face.loops.map { loop -> Loop(loop.coedges.map { if (it.edge === rail) it.copy(edge = seam) else it }) }
            Face(face.surface, face.forward, loops, face.name)
        }
        return Body(faces) to seam
    }

    private fun corners(body: Body, seam: Edge): TouchingCorners {
        val move = OffsetMove({ -inset }, fit, closing = true)
        val surfaces = body.facesOn(seam).associateWith(move::surfaceOf)
        return TouchingCorners(move, fit, surfaces, { false }, body.facesOf, body.edgesAt)
    }

    @Test
    fun bothEndsFollowTheCommonNormalWithoutFittingTheSpline() {
        val (part, seam) = bar()
        for (size in listOf(10, 1000)) {
            val boxes = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * it), "far$it").faces }
            val test = corners(Body(part.faces + boxes), seam)
            val before = MoveWork.edgesCarried
            for (end in listOf(seam.startVertex, seam.endVertex)) {
                assertTrue(test.onCurves(end, end.position - Vec3.Y * inset))
            }
            assertEquals(0L, MoveWork.edgesCarried - before)
        }
    }

    @Test
    fun aCornerSlidingAlongTheSeamStillNeedsItsCurve() {
        val (body, seam) = bar()
        val test = corners(body, seam)
        val at = seam.midpoint - Vec3.Y * inset
        val before = MoveWork.edgesCarried
        assertTrue(test.onCurves(seam.startVertex, at))
        assertTrue(MoveWork.edgesCarried > before)
        assertFalse(test.onCurves(seam.startVertex, at + Vec3.X * inset))
    }
}
