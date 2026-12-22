package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OffsetClearanceTest {
    private val fit = Tolerance.DEFAULT
    private val region = Aabb(Vec3(1.0, -1.0, 0.0), Vec3(3.0, 1.0, 1.0))

    private fun wall(spans: Int, move: Double, rise: Double = 0.0): OffsetSurface {
        val u = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val v = listOf(0.0, 0.0) + (0..spans).map(Int::toDouble) + List(2) { spans.toDouble() }
        val net = listOf(-1.0, 0.0, 1.0).map { y ->
            val x = if (y == 0.0) 2.0 + rise * 2.0 else 2.0
            (0..spans + 1).map { z -> Vec3(x, y, (v[z + 1] + v[z + 2]) / 2.0) }
        }
        return OffsetSurface(BSplineSurface(2, 2, u, v, net), move)
    }

    @Test
    fun onlySpansBesideTheCylinderNeedTheirNormals() {
        val cylinder = Cylinder(Frame.WORLD, 2.25)
        val counts = listOf(10, 1000).map { spans ->
            val skin = wall(spans, 0.5)
            val pieces = TracingWork.pieces
            val cells = TracingWork.cells
            val met = assertIs<SurfaceIntersection.Curves>(intersect(skin, cylinder, fit, region, fit.linear))
            assertTrue(met.curves.isEmpty())
            assertEquals(cells, TracingWork.cells)
            TracingWork.pieces - pieces
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun theOffsetCanLieOnEitherSideOfTheRoundWall() {
        val outside = wall(1, 0.5)
        val inside = wall(1, -0.5)
        val sphere = Sphere(Frame.WORLD, 2.25)
        val cylinder = Cylinder(Frame.WORLD, 2.0)
        assertTrue(outside.bends.clearOf(sphere, region, 0.0, fit))
        assertTrue(inside.bends.clearOf(cylinder, region, 0.0, fit))
        assertFalse(outside.bends.clearOf(sphere, region, 0.5, fit))
        assertFalse(outside.bends.clearOf(Cylinder(Frame.WORLD, 2.5), region, 0.0, fit))
    }

    @Test
    fun aTurningNormalCanPutTheEdgeAcrossThePlane() {
        val skin = wall(1, 0.5, 0.25)
        val plane = Plane(Frame.fromZ(Vec3.X * 2.49, Vec3.X))
        assertTrue(plane.signedDistance(skin.point(Vec2(0.5, 0.5))) > 0.0)
        assertTrue(plane.signedDistance(skin.point(Vec2(1.0, 0.5))) < 0.0)
        assertFalse(skin.bends.clearOf(plane, region, 0.0, fit))
    }

    @Test
    fun aPlacedWallReadsTheSameNormalBounds() {
        val skin = wall(1, 0.5)
        val turn = Transform.rotation(Vec3(1.0, 2.0, 3.0), 0.7, Vec3(4.0, -1.0, 2.0))
        val far = Cylinder(Frame.WORLD, 2.25)
        val touching = Cylinder(Frame.WORLD, 2.5)
        assertTrue(skin.bends.clearOf(far, region, 0.0, fit))
        val before = TracingWork.pieces
        val moved = skin.transformed(turn)
        val box = Aabb.of(region.corners.map(turn::point))
        assertTrue(moved.bends.clearOf(far.transformed(turn), box, 0.0, fit))
        assertFalse(moved.bends.clearOf(touching.transformed(turn), box, 0.0, fit))
        assertEquals(before, TracingWork.pieces)
    }

    @Test
    fun aCrossingJustPastTheBorderCannotBeExcluded() {
        val skin = wall(1, -0.001)
        val query = Aabb(Vec3(1.99, 1.002, 0.0), Vec3(2.01, 1.012, 1.0))
        val y = 1.0 + query.size.length * PAST_BORDER / 2.0
        val crossing = Vec3(1.999, y, 0.5)
        val cylinder = Cylinder(Frame.WORLD, hypot(crossing.x, crossing.y))
        assertTrue(query.contains(crossing, fit.linear))
        assertEquals(0.0, cylinder.signedDistance(crossing), fit.linear)
        assertFalse(skin.bends.clearOf(cylinder, query, 0.0, fit))
    }

    @Test
    fun anInwardWallStillCrossesAfterTurningAndReflecting() {
        val wall = wall(1, -0.5)
        val cylinder = Cylinder(Frame.WORLD, hypot(1.5, 0.5))
        val turn = Transform.rotation(Vec3.Z, 0.5)
        val reflect = Transform.reflection(Vec3.ZERO, Vec3.Y)
        val shift = Transform.translation(Vec3(3.0, -4.0, 5.0))
        val near = Aabb(Vec3(1.49, -0.8, 0.0), Vec3(1.51, 0.8, 1.0))
        val placed = wall.transformed(turn).transformed(shift)
        for (move in listOf(Transform.IDENTITY, reflect)) {
            val combined = move after shift after turn
            val skin = placed.transformed(move)
            val cut = cylinder.transformed(combined)
            val box = Aabb.of(near.corners.map(combined::point))
            assertFalse(skin.bends.clearOf(cut, box, 0.0, fit))
            val first = intersect(skin, cut, fit, box, fit.linear)
            val second = intersect(cut, skin, fit, box, fit.linear)
            assertEquals(2, assertIs<SurfaceIntersection.Curves>(first).curves.size)
            assertEquals(2, assertIs<SurfaceIntersection.Curves>(second).curves.size)
        }
    }

    @Test
    fun aCylinderCuttingTheOffsetStillHasBothLines() {
        val cylinder = Cylinder(Frame.WORLD, hypot(2.5, 0.5))
        val skin = wall(1, 0.5)
        assertFalse(skin.bends.clearOf(cylinder, region, 0.0, fit))
        val met = assertIs<SurfaceIntersection.Curves>(intersect(skin, cylinder, fit, region, fit.linear))
        assertEquals(2, met.curves.size)
    }
}
