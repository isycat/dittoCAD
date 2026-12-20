package dittocad.kernel

import dittocad.kernel.construct.CrossingSupports
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.readTo
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CrossingRoundsTest {
    private val radius = 0.4
    private val width = 0.4
    private val thickness = 0.1
    private val ring = Solids.cylinder(12.0, width, "ring", Frame(Vec3.ZERO, Vec3.Y, Vec3.Z)).orThrow()
        .faces.single { it.surface is Cylinder }
    private val shaft = Solids.cylinder(10.0, width, "shaft", Frame(Vec3.ZERO, Vec3.Z, Vec3.X)).orThrow()
        .faces.single { it.surface is Cylinder }
    private val ends = Solids.box(Vec3(width, width, width), "block", Frame.WORLD.copy(origin = Vec3(-width / 2, 0.0, 0.0))).orThrow()
        .faces.filter { abs(it.normalAt(Vec3.ZERO) dot Vec3.X) == 1.0 }
    private val fit = Tolerance.DEFAULT
    private val walls = CrossingSupports(ring, shaft, ends, fit)

    // Circular cubic end sections joined linearly, like a fitted patch with a small chord error.
    private fun section(t: Double): List<Vec3> {
        val h = 10.0 + radius
        val b = 12.0 + radius
        val z = sqrt(h * h - t * t)
        val y = sqrt(b * b - z * z)
        val centre = Vec3(t, y, z)
        val a = Vec3(t, 0.0, z) / h
        val c = Vec3(0.0, y, z) / b
        val cosine = a dot c
        val length = 4.0 / 3 * tan(acos(cosine) / 4)
        val start = a + (c - a * cosine).normalized() * length
        val end = c + (a - c * cosine).normalized() * length
        return listOf(a, start, end, c).map { centre - it * radius }
    }

    private fun fitted(bump: Double = 0.0): BSplineSurface {
        val first = section(-0.25)
        val last = section(0.25)
        val net = first.indices.map { i ->
            val deviation = if (i == 1) bump else 0.0
            listOf(first[i], (first[i] + last[i]) / 2.0 + Vec3.Z * deviation, last[i])
        }
        val u = List(4) { 0.0 } + List(4) { 1.0 }
        val v = List(3) { 0.0 } + List(3) { 1.0 }
        return BSplineSurface(3, 2, u, v, net).readTo(0.01)
    }

    @Test
    fun theRoundGrowsBetweenTheSmallerCylinders() {
        val roll = assertNotNull(walls.read(fitted(), -thickness))
        assertEquals(radius + thickness, roll.pipe.radius, fit.linear)
        ends.forEach { end ->
            val plane = end.surface.offset(if (end.forward) -thickness else thickness) as Plane
            val a = roll.touching(shaft, plane)
            val b = roll.touching(ring, plane)
            assertEquals(10.0 - thickness, hypot(a.x, a.z), fit.linear)
            assertEquals(12.0 - thickness, hypot(b.y, b.z), fit.linear)
            assertEquals(width / 2 - thickness, abs(a.x), fit.linear)
            assertEquals(width / 2 - thickness, abs(b.x), fit.linear)
            val seam = roll.section(plane) as IntersectionCurve
            val cut = seam.point((seam.knots.first() + seam.knots.last()) / 2)
            assertEquals(0.0, plane.signedDistance(cut), fit.linear)
            assertEquals(0.0, roll.pipe.signedDistance(cut), fit.linear)
        }
    }

    @Test
    fun aMoreAccurateFileDoesNotPermitThisFit() {
        assertNull(walls.read(fitted().readTo(fit.linear), -thickness))
    }

    @Test
    fun theSameContactsDoNotProveAPatchWithABulge() {
        assertNull(walls.read(fitted(0.2), -thickness))
    }
}
