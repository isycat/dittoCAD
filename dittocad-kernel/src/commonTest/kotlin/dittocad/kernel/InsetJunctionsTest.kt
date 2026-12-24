package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.InsetJunctions
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class InsetJunctionsTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5

    private fun roundedPost(): Body {
        val foot = Vec2(-2.0, -2.0)
        val sides = listOf(
            Segment.LineTo(Vec2(1.0, -2.0)),
            Segment.LineTo(Vec2(1.0, 0.0)),
            Segment.ArcTo(Vec2(0.0, 1.0), Vec2(0.0, 0.0), true),
            Segment.LineTo(Vec2(-2.0, 1.0)),
            Segment.LineTo(foot),
        )
        val profile = Profile(ProfileLoop.Path(foot, sides))
        val post = Solids.extrude(profile, Frame(-Vec3.Z * wall, Vec3.X, Vec3.Y), 3.0, "post").orThrow()
        val plate = box(8.0, 8.0, 2.0, Vec3(-4.0, -4.0, -2.0), "plate")
        return Booleans.union(plate, post).orThrow()
    }

    // A quarter circle stored as a rational quadratic in the plane of the plate.
    private fun asSpline(part: Body): Body {
        val arc = part.edges.single { it.curve is Circle && abs(it.midpoint.z) < fit.linear }
        val points = listOf(arc.startVertex.position, Vec3(1.0, 1.0, 0.0), arc.endVertex.position)
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val curve = BSplineCurve(2, knots, points, listOf(1.0, sqrt(0.5), 1.0))
        val seam = Edge(curve, 0.0, 1.0, arc.startVertex, arc.endVertex)
        return Body(
            part.faces.map { face ->
                face.withLoops(
                    face.loops.map { loop ->
                        Loop(loop.coedges.map { if (it.edge === arc) Coedge(seam, it.forward) else it })
                    },
                )
            },
        )
    }

    @Test
    fun aRoundedPostKeepsThePlateAndTheRollOneWallFromTheirOutside() {
        val part = asSpline(roundedPost())
        val planes = part.faces.filter { it.surface is Plane }
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val group = Body(part.faces + far)
            val hollow = box(0.5, 0.5, 1.25, Vec3(0.2, 0.2, -1.0), "hollow")
            val before = BooleanWork.edgePairs
            val result = InsetJunctions(group, wall, fit, emptySet()).trim(hollow, planes)
            val work = BooleanWork.edgePairs - before
            assertTrue(BodyCheck.findings(result, fit).isEmpty())
            assertEquals(Containment.INSIDE, result.locate(Vec3(0.25, 0.25, -0.25), fit))
            assertEquals(Containment.OUTSIDE, result.locate(Vec3(0.6, 0.6, -0.25), fit))
            assertEquals(Containment.INSIDE, result.locate(Vec3(0.6, 0.6, -0.6), fit))
            val opened = InsetJunctions(group, wall, fit, planes.map { it.name }.toSet())
            assertSame(hollow, opened.trim(hollow, planes))
            work
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
