package dittocad.kernel

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Parabola
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Faces drafted 1° as the Wabeco plate's are, pulled metres apart: where they meet is had by formula, with no cell
 * searched. Searched for, a top pulled 3 m past a slot's end, and a slot's end 4 m along beside the plate's rim, ran
 * out of cells (report 166).
 */
class DraftedFacesFarApartTest {
    private val tolerance = Tolerance.DEFAULT

    /** A 1° drafted end 6 wide about z, widening as z grows: a slot's end on the plate. */
    private val draft = tan(PI / 180.0)
    private val end = Cone(Frame.WORLD, 6.0, draft)

    @Test
    fun aTopDraftedAsTheEndCutsItInAParabolaThreeMetresLong() {
        // 1 below the end's highest side, tilted up with it: as a drafted top pulled 3000 mm past a drafted slot's end.
        val tilt = PI / 180.0
        val top = Plane(Frame(Vec3(0.0, 5.0, 0.0), Vec3.X, Vec3(0.0, sin(tilt), cos(tilt))))
        val region = Aabb(Vec3(-90.0, -30.0, -30.0), Vec3(90.0, 120.0, 3030.0))
        val before = TracingWork.cells
        val found = assertIs<SurfaceIntersection.Curves>(intersect(top, end, tolerance, region))
        assertEquals(0L, TracingWork.cells - before, "cells traced")
        val parabola = assertIs<Parabola>(found.curves.single())
        val points = (0..4000).map { parabola.point(it / 4000.0) }
        points.forEach { p ->
            assertTrue(abs(top.signedDistance(p)) < tolerance.linear, "on the top: $p")
            assertTrue(abs(end.signedDistance(p)) < tolerance.linear, "on the end: $p ${end.signedDistance(p)}")
        }
        listOf(points.first(), points.last()).forEach { assertTrue(!region.contains(it), "past the region: $it") }
        assertTrue(points.any { region.contains(it) && it.z > 2900.0 }, "the curve runs to the far end")
    }

    /**
     * A drafted slot's end, about an axis 75.5 off the plate's own, meets its 89.5 rim along the rim's lines: one loop
     * round the rim on the nappe the end widens on, from where the end first reaches the rim, 516 up, to 9166 up.
     */
    @Test
    fun aDraftedEndBesideARimMeetsItAlongTheRimsLines() {
        val rim = Cylinder(Frame.WORLD, 89.5)
        val slotEnd = Cone(Frame(Vec3(75.5, 0.0, 0.0), Vec3.X, Vec3.Y), 5.0, draft)
        val region = Aabb(Vec3(35.0, -115.0, -40.0), Vec3(130.0, 115.0, 4040.0))
        val before = TracingWork.cells
        val found = assertIs<SurfaceIntersection.Curves>(intersect(rim, slotEnd, tolerance, region))
        assertEquals(0L, TracingWork.cells - before, "cells traced")
        val points = assertIs<IntersectionCurve>(found.curves.single()).trace.points
        points.forEach { p ->
            assertTrue(abs(rim.signedDistance(p)) < 1e-6, "on the rim: $p")
            assertTrue(abs(slotEnd.signedDistance(p)) < 1e-6, "on the end: $p")
        }
        assertEquals((89.5 - 75.5 - 5.0) / draft, points.minOf { it.z }, 1e-3)
        assertEquals((89.5 + 75.5 - 5.0) / draft, points.maxOf { it.z }, 1e-3)
    }
}
