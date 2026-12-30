package dittocad.kernel

import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.ContactProjection
import dittocad.kernel.geometry.ContactWork
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TracedContactTest {
    private val fit = Tolerance.DEFAULT
    private val upright = Cylinder(Frame(Vec3.Y, Vec3.X, Vec3.Y), 1.0)
    private val rim = Cylinder(Frame(Vec3.Y * 2.0, Vec3.Y, Vec3.Z), 2.0)

    private fun branches(): List<TouchingBranch> {
        val crossing = intersect(upright, rim, fit)
        assertTrue(crossing is SurfaceIntersection.Curves)
        return crossing.curves.filterIsInstance<TouchingBranch>().also { assertTrue(it.isNotEmpty()) }
    }

    @Test
    fun aTraceOnAnotherCylinderOrItsEndCapUsesTheGeneralSearch() {
        val branch = branches().first()
        val end = branch.start.length + branch.tail.trace.lengths.last()
        val crossing = Cylinder(Frame.WORLD, 2.0)
        assertNull(ContactProjection(crossing, branch, branch.start.length, end).along(Vec3.Y))
        assertNull(ContactProjection(upright, branch, 0.0, end).along(Vec3.Y))
    }

    @Test
    fun enlargingTheCylinderDoesNotMultiplyTheNumberOfContactTangents() {
        val slant = (Vec3.X + Vec3.Z).normalized()
        val axes = listOf(Vec3.X, Vec3.Y, Vec3.Z, slant)
        for (branch in branches()) {
            val start = branch.start.length
            val end = start + branch.tail.trace.lengths.last()
            for (radius in listOf(10.0, 1000.0)) {
                val curve = ContactCurve(branch, Cylinder(upright.frame, radius))
                val before = ContactWork.rates
                val stops = curve.outermost(axes, start, end)
                assertEquals(0L, ContactWork.rates - before)
                val points = (listOf(start, end) + stops).map(curve::point)
                val box = Aabb.of(points)
                val highest = points.maxOf { it dot slant }
                val lowest = points.minOf { it dot slant }
                for (i in 0..SAMPLES) {
                    val point = curve.point(start + (end - start) * i / SAMPLES)
                    assertTrue(box.contains(point, fit.linear))
                    assertTrue((point dot slant) in lowest - fit.linear..highest + fit.linear)
                }
            }
        }
    }

    private companion object {
        const val SAMPLES = 256
    }
}
