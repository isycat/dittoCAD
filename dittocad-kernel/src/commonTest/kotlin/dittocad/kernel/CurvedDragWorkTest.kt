package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.BendLookupWork
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.geometry.tracedThrough
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Curved faces dragged beside quadrics, tori, and B-spline walls follow only the single ring or branch the edge sits
 * on, without tracing the unused sibling ring, searching 3D cover cells, or re-searching spline curvature bounds on
 * every drag step, and their work does not grow with unrelated faces or spline spans.
 */
class CurvedDragWorkTest {
    private val fit = Tolerance.DEFAULT

    private fun boreIntoGroove(): Body {
        val plate = Solids.box(Vec3(20.0, 20.0, 6.0), "plate", Frame(Vec3(-10.0, -10.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val bore = Solids.cylinder(2.0, 10.0, "bore", Frame.fromZ(Vec3(0.0, 0.0, -2.0), Vec3.Z)).orThrow()
        val groove = Solids.cylinder(3.0, 30.0, "groove", Frame.fromZ(Vec3(-15.0, 0.5, 7.0), Vec3.X)).orThrow()
        return Booleans.subtract(Booleans.subtract(plate, bore).orThrow(), groove).orThrow()
    }

    private fun boreIntoCone(): Body {
        val plate = Solids.box(Vec3(20.0, 20.0, 6.0), "plate", Frame(Vec3(-10.0, -10.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val bore = Solids.cylinder(1.5, 10.0, "bore", Frame.fromZ(Vec3(0.0, 0.0, -2.0), Vec3.Z)).orThrow()
        val frustum = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(5.0, 0.0), Vec2(2.6, 24.0), Vec2(0.0, 24.0)))
        val coneFrame = Frame(Vec3(-12.0, 0.4, 7.0), Vec3.Z, Vec3.X)
        val cone = Solids.revolve(frustum, coneFrame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), TWO_PI, "cone").orThrow()
        return Booleans.subtract(Booleans.subtract(plate, bore).orThrow(), cone).orThrow()
    }

    private fun boreIntoTorus(): Body {
        val plate = Solids.box(Vec3(20.0, 20.0, 8.0), "plate", Frame(Vec3(-10.0, -10.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val bore = Solids.cylinder(1.5, 12.0, "bore", Frame.fromZ(Vec3(0.0, 0.0, -2.0), Vec3.Z)).orThrow()
        val torusFrame = Frame(Vec3(0.0, 0.4, 15.0), Vec3.X, Vec3.Y)
        val torus = Solids.revolve(
            Profile.circle(3.0, Vec2(8.0, 0.0)),
            torusFrame,
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            TWO_PI,
            "torus",
        ).orThrow()
        return Booleans.subtract(Booleans.subtract(plate, bore).orThrow(), torus).orThrow()
    }

    private fun boreIntoLoft(): Body {
        fun dShape(radius: Double, shiftX: Double = 0.0) = Profile(
            ProfileLoop.Path(
                Vec2(shiftX, -radius),
                listOf(
                    Segment.ArcTo(Vec2(shiftX, radius), Vec2(shiftX, 0.0), counterclockwise = true),
                    Segment.LineTo(Vec2(shiftX, -radius)),
                ),
            ),
        )
        val loft = Solids.loft(
            listOf(
                LoftSection.Planar(dShape(20.0), Frame(Vec3.ZERO, Vec3.X, Vec3.Y)),
                LoftSection.Planar(dShape(17.0, 2.0), Frame(Vec3(0.0, 0.0, 10.0), Vec3.X, Vec3.Y)),
                LoftSection.Planar(dShape(15.0), Frame(Vec3(0.0, 0.0, 20.0), Vec3.X, Vec3.Y)),
            ),
            "loft",
        ).orThrow()
        val bore = Solids.cylinder(2.5, 25.0, "bore", Frame.fromZ(Vec3(5.0, 0.0, 10.0), Vec3.X)).orThrow()
        return Booleans.subtract(loft, bore).orThrow()
    }

    private fun smoothWaveWall(spans: Int): BSplineSurface {
        val knotsU = listOf(0.0, 0.0, 0.0) + (1 until spans).map(Int::toDouble) +
            listOf(spans.toDouble(), spans.toDouble(), spans.toDouble())
        val knotsV = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val net = (0..(spans + 1)).map { i ->
            val x = (knotsU[i + 1] + knotsU[i + 2]) / 2.0
            listOf(Vec3(x, 0.0, 0.0), Vec3(x, 2.0, 0.5 + 0.1 * sin(x)), Vec3(x, 4.0, 0.0))
        }
        return BSplineSurface(2, 2, knotsU, knotsV, net)
    }

    @Test
    fun movingABoreAgainstAGrooveOrConeTracesOnlyOneRingPerStep() {
        for (body in listOf(boreIntoGroove(), boreIntoCone())) {
            val wall = body.faces.single { it.surface is Cylinder && it.name.value.startsWith("bore") }
            assertTrue(wall.edges.any { it.curve is IntersectionCurve })
            forgetLately()
            val ringsBefore = TracingWork.rulingRings
            val cellsBefore = TracingWork.cells
            val first = Shells.moveFace(body, wall.name, 0.05, fit).orThrow()
            assertEquals(1L, TracingWork.rulingRings - ringsBefore, "only the single active ring is traced per step")
            assertEquals(0L, TracingWork.cells - cellsBefore, "no 3D cover cell search")
            assertEquals(body.faces.size, first.faces.size)
            val recipe = assertNotNull(FaceRefit.move(body, first, wall.name, 0.05, fit))
            val refitRingsBefore = TracingWork.rulingRings
            val preview = assertNotNull(recipe.at(0.10))
            assertEquals(1L, TracingWork.rulingRings - refitRingsBefore, "refit step traces only the single active ring")
            val full = Shells.moveFace(body, wall.name, 0.10, fit).orThrow()
            assertNear(checkedProperties(full).volume, checkedProperties(preview).volume, relative = 1e-9, what = "refit volume")
        }
    }

    @Test
    fun movingABoreAgainstASkewTorusFollowsWithoutCoverCells() {
        val body = boreIntoTorus()
        val wall = body.faces.single { it.surface is Cylinder && it.name.value.startsWith("bore") }
        assertTrue(wall.edges.any { it.curve is IntersectionCurve })
        forgetLately()
        val cellsBefore = TracingWork.cells
        val followedBefore = TracingWork.followed
        val first = Shells.moveFace(body, wall.name, 0.05, fit).orThrow()
        assertEquals(0L, TracingWork.cells - cellsBefore, "skew cylinder-torus edge followed without 3D cover search")
        assertTrue(TracingWork.followed > followedBefore, "edge followed through its midpoint")
        val recipe = assertNotNull(FaceRefit.move(body, first, wall.name, 0.05, fit))
        val refitCellsBefore = TracingWork.cells
        val preview = assertNotNull(recipe.at(0.10))
        assertEquals(0L, TracingWork.cells - refitCellsBefore, "refit preview stays off cover cells")
        val full = Shells.moveFace(body, wall.name, 0.10, fit).orThrow()
        assertNear(checkedProperties(full).volume, checkedProperties(preview).volume, relative = 1e-9, what = "torus refit volume")
    }

    @Test
    fun draggingABoreBesideALoftWallReusesBendBoundsAcrossSteps() {
        val body = boreIntoLoft()
        val wall = body.faces.single { it.surface is Cylinder && it.name.value.startsWith("bore") }
        assertTrue(wall.edges.any { it.curve is IntersectionCurve })
        forgetLately()
        val bendBefore1 = TracingWork.bendSearches
        val cellsBefore1 = TracingWork.cells
        val step1 = Shells.moveFace(body, wall.name, 0.05, fit).orThrow()
        val bend1 = TracingWork.bendSearches - bendBefore1
        assertEquals(0L, TracingWork.cells - cellsBefore1)
        assertTrue(bend1 > 0L, "first step warms curvature bounds on the spline wall")

        val bendBefore2 = TracingWork.bendSearches
        val cellsBefore2 = TracingWork.cells
        val step2 = Shells.moveFace(body, wall.name, 0.06, fit).orThrow()
        val bend2 = TracingWork.bendSearches - bendBefore2
        assertEquals(0L, TracingWork.cells - cellsBefore2)
        assertTrue(bend2 < bend1, "second drag step reuses covering bend bounds: $bend2 vs $bend1")

        val recipe = assertNotNull(FaceRefit.move(body, step1, wall.name, 0.05, fit))
        val preview = assertNotNull(recipe.at(0.06))
        forgetLately()
        val fresh = Shells.moveFace(body, wall.name, 0.06, fit).orThrow()
        assertNear(checkedProperties(fresh).volume, checkedProperties(step2).volume, relative = 1e-9, what = "cached bends match fresh")
        assertNear(checkedProperties(fresh).volume, checkedProperties(preview).volume, relative = 1e-9, what = "refit matches fresh")
    }

    @Test
    fun curvedFaceDragBendReuseDoesNotGrowWithUnrelatedSplineSpans() {
        val region = Aabb(Vec3(2.0, 0.5, -2.0), Vec3(5.0, 3.5, 2.0))
        val step2Counts = listOf(10, 1_000).map { spans ->
            forgetLately()
            val wall = smoothWaveWall(spans)
            fun ring(radius: Double): IntersectionCurve {
                val cyl = Cylinder(Frame.fromZ(Vec3(3.5, 2.0, 0.0), Vec3.Z), radius)
                val near = Vec3(3.5 + radius, 2.0, wall.point(Vec2(3.5 + radius, 0.5)).z)
                return assertNotNull(tracedThrough(cyl, wall, fit, region, near))
            }
            val bendBefore1 = TracingWork.bendSearches
            ring(0.60)
            val bend1 = TracingWork.bendSearches - bendBefore1
            assertTrue(bend1 > 0L, "step 1 searches wall bends for $spans spans")

            val bendBefore2 = TracingWork.bendSearches
            val nodesBefore2 = BendLookupWork.nodes
            val cached = ring(0.62)
            val bend2 = TracingWork.bendSearches - bendBefore2
            val nodes2 = BendLookupWork.nodes - nodesBefore2
            assertTrue(bend2 < bend1, "step 2 reuses covering bounds for $spans spans: $bend2 vs $bend1")

            forgetLately()
            val fresh = ring(0.62)
            for (point in cached.trace.points) {
                assertTrue(abs(wall.signedDistance(point)) <= fit.linear)
                assertTrue(fresh.point(fresh.parameter(point)).distanceTo(point) <= fit.linear)
            }
            bend2 to nodes2
        }
        assertTrue(
            step2Counts.last().first <= step2Counts.first().first,
            "step 2 bend searches do not grow between 10 and 1,000 spans: ${step2Counts.first().first} vs ${step2Counts.last().first}",
        )
        assertTrue(
            step2Counts.last().second < 1_000L,
            "step 2 BoxTree node visits stay logarithmic on 1,000 spans: ${step2Counts.last().second}",
        )
    }

    @Test
    fun curvedFaceMoveWorkDoesNotGrowWithUnrelatedFaces() {
        val counts = listOf(10, 1_000).map { unrelated ->
            val extra = (1..unrelated).flatMap { index ->
                val at = Frame(Vec3(50.0 + 10.0 * index, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "other$index", at).orThrow().faces
            }
            val body = Body(boreIntoGroove().faces + extra)
            val wall = body.faces.single { it.surface is Cylinder && it.name.value.startsWith("bore") }
            forgetLately()
            val before = listOf(
                TracingWork.rulingRings,
                TracingWork.cells,
                TracingWork.followed,
            )
            Shells.moveFace(body, wall.name, 0.05, fit).orThrow()
            val after = listOf(
                TracingWork.rulingRings,
                TracingWork.cells,
                TracingWork.followed,
            )
            val delta = after.zip(before) { now, was -> now - was }
            assertEquals(1L, delta[0], "only one ring traced")
            assertEquals(0L, delta[1], "zero cover cells searched")
            delta
        }
        assertEquals(counts.first(), counts.last(), "tracing work is identical beside 10 and 1,000 unrelated boxes")
    }
}
