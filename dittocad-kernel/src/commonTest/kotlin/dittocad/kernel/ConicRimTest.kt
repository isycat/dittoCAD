package dittocad.kernel

import dittocad.kernel.construct.Arranged
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.MoveSupports
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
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
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConicRimTest {
    private val fit = Tolerance.DEFAULT

    private fun sector(angle: Double): Body {
        val profile = Profile.polygon(listOf(Vec2(10.0, 0.0), Vec2(12.0, 0.0), Vec2(12.0, 2.0), Vec2(10.0, 2.0)))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return withCurvedRim(Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, angle, "sector").orThrow())
    }

    private fun withCurvedRim(part: Body): Body {
        val rim = part.faces.first { it.surface is Plane && it.edges.any { edge -> edge.curve is Circle } }
        val edges = rim.edges.associateWith { edge ->
            val a = edge.startVertex
            val b = edge.endVertex
            when (val curve = edge.curve) {
                is Line -> Edge(BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(a.position, b.position)), 0.0, 1.0, a, b)
                is Circle -> Edge(Ellipse(curve.frame, curve.radius, curve.radius), edge.start, edge.end, a, b)
                else -> edge
            }
        }
        return Body(
            part.faces.map { face ->
                val loops = face.loops.map { loop ->
                    Loop(loop.coedges.map { use -> edges[use.edge]?.let { Coedge(it, use.forward) } ?: use })
                }
                Face(face.surface, face.forward, loops, face.name)
            },
        )
    }

    @Test
    fun anArcCanCrossTheLandingBetweenClearEndpoints() {
        val start = Vec2(0.0, 0.0)
        val path = ProfileLoop.Path(
            start,
            listOf(
                Segment.LineTo(Vec2(0.0, -1.0)),
                Segment.LineTo(Vec2(3.0, -1.0)),
                Segment.LineTo(Vec2(3.0, 0.0)),
                Segment.ArcTo(Vec2(1.0, 0.0), Vec2(2.0, 0.0), true),
                Segment.LineTo(start),
            ),
        )
        val part = withCurvedRim(Solids.extrude(Profile(path), Frame.WORLD, 2.0, "arc").orThrow())
        val top = part.faces.single { it.surface is Plane && it.edges.all { edge -> edge.midpoint.y == 0.0 } }
        assertFalse(MoveSupports(part, top, 0.5, fit).leavesOpenRim())
        assertTrue(MoveSupports(part, top, 1.5, fit).leavesOpenRim())
    }

    @Test
    fun theBoreMustClearTheEntireRim() {
        val body = sector(PI / 6)
        val bore = body.faces.single { it.surface is Cylinder && !it.forward }
        assertTrue(MoveSupports(body, bore, 0.5, fit).leavesOpenRim())
        assertFalse(MoveSupports(body, bore, 0.1, fit).leavesOpenRim())
        assertFalse(MoveSupports(body, bore, -0.5, fit).leavesOpenRim())
        val end = body.faces.first { it.surface is Plane && it.edges.none { edge -> edge.curve is Circle || edge.curve is Ellipse } }
        assertTrue(MoveSupports(body, end, 0.5, fit).leavesOpenRim())
    }

    @Test
    fun onlyTheNearbyBoreRimIsRead() {
        val part = sector(PI / 6)
        val bore = part.faces.single { it.surface is Cylinder && !it.forward }
        fun work(count: Int): Long {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3.X * (it + 10.0) * 2.0, "box$it") }
            val body = Body(part.faces + others.flatMap { it.faces })
            val before = MoveWork.rimEdges
            assertNull(Arranged.movedOrNull(body, bore.name, 0.5, fit))
            return MoveWork.rimEdges - before
        }
        assertEquals(4L, work(10))
        assertEquals(4L, work(1_000))
    }
}
