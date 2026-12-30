package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Setback
import dittocad.kernel.blend.SetbackWork
import dittocad.kernel.blend.amongPlanes
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.MeasureWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChamferSlowPathWorkTest {
    private val fit = Tolerance.DEFAULT

    private fun splineWallBlock(): Body {
        val spline = BSplineCurve(
            degree = 3,
            givenPoints = listOf(Vec3(0.0, 0.0, 0.0), Vec3(3.0, 1.5, 0.0), Vec3(7.0, 1.5, 0.0), Vec3(10.0, 0.0, 0.0)),
            givenKnots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
        )
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.CurveTo(Vec2(10.0, 0.0), spline),
                    Segment.LineTo(Vec2(10.0, -6.0)),
                    Segment.LineTo(Vec2(0.0, -6.0)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        return Solids.extrude(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 8.0, "splineBlock", fit).orThrow()
    }

    @Test
    fun setbackCachesBSplineExtensionAcrossAllSamples() {
        val block = splineWallBlock()
        val splineFace = block.faces.first { it.surface is BSplineSurface }
        val topEdge = splineFace.edges.first { edge ->
            block.facesOn(edge).any { it !== splineFace && it.surface is Plane } &&
                edge.startVertex.position.z > 7.5 &&
                edge.endVertex.position.z > 7.5
        }
        val setback = Setback(fit)
        val before = SetbackWork.extensions
        val sampleCount = 20
        val feet = (0 until sampleCount).map { i ->
            val t = topEdge.start + (topEdge.end - topEdge.start) * (i + 0.5) / sampleCount
            val p = topEdge.curve.point(t)
            val travel = topEdge.curve.derivative(t).normalized()
            val into = (splineFace.normalAt(p) cross travel).normalized()
            val dir = if (into.z < 0.0) into else -into
            setback.at(splineFace, p, travel, dir, 0.5)
        }
        val extensions = SetbackWork.extensions - before
        assertEquals(sampleCount, feet.size)
        assertEquals(1L, extensions)
    }

    @Test
    fun chamferOnSplineEdgeExtendsBSplineSurfaceOncePerPair() {
        val block = splineWallBlock()
        val splineFace = block.faces.first { it.surface is BSplineSurface }
        val topEdge = splineFace.edges.first { edge ->
            block.facesOn(edge).any { it !== splineFace && it.surface is Plane } &&
                edge.startVertex.position.z > 7.5 &&
                edge.endVertex.position.z > 7.5
        }
        val before = SetbackWork.extensions
        val made = Blends.chamfer(block, listOf(topEdge), 0.5, "ch", fit).orThrow()
        val extensions = SetbackWork.extensions - before
        assertTrue(BodyCheck.wholeSince(made, listOf(block), fit))
        assertTrue(MassProperties.taken(block, made, block.bounds) > 0.1)
        assertTrue(extensions <= 2L, "expected at most 2 B-spline extensions, got $extensions")
    }

    @Test
    fun amongPlanesAndCarriedChamferScaleIndependentlyOfUnrelatedBoxes() {
        fun chamferWork(count: Int, offsetY: Double): Pair<Double, Long> {
            val block = Solids.box(Vec3(10.0, 10.0, 10.0), "block", Frame(Vec3(0.0, offsetY, 0.0), Vec3.X, Vec3.Y)).orThrow()
            val edge = block.edges.first()
            val far = List(count) { i ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", Frame(Vec3(30.0 + 2.0 * i, offsetY, 0.0), Vec3.X, Vec3.Y)).orThrow()
            }
            val stock = Body(block.faces + far.flatMap { it.faces })
            assertTrue(amongPlanes(stock, listOf(edge)))
            val before = MeasureWork.points
            val made = Blends.chamfer(stock, listOf(edge), 1.0, "ch", fit, second = 0.5).orThrow()
            val points = MeasureWork.points - before
            assertTrue(BodyCheck.wholeSince(made, listOf(stock), fit))
            return MassProperties.taken(stock, made, block.bounds) to points
        }
        val (taken10, points10) = chamferWork(10, offsetY = 0.0)
        val (taken1000, points1000) = chamferWork(1_000, offsetY = 50.0)
        assertEquals(taken10, taken1000, fit.linear)
        assertEquals(points10, points1000)
        val spline = splineWallBlock()
        val splineFace = spline.faces.first { it.surface is BSplineSurface }
        assertFalse(amongPlanes(spline, listOf(splineFace.edges.first())))
    }
}
