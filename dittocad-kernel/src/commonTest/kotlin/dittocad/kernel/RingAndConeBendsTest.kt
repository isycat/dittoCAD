package dittocad.kernel

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.PIECE_BEND
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.bendAlong
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RingAndConeBendsTest {
    @Test
    fun aShallowConeTurnsItsLinesLessThanItsNormals() {
        val reach = 1.0
        for (slope in listOf(-0.01, 0.01)) {
            val cone = Cone(Frame.WORLD, 10.0, slope)
            val point = cone.point(Vec2(0.0, 0.0))
            val heading = Vec3(slope, 0.0, 1.0).normalized()
            val bound = cone.bendAlong(listOf(heading), point, reach)
            val angle = reach / cone.radius
            val other = cone.point(Vec2(angle, 0.0))
            assertTrue(point.distanceTo(other) <= reach)
            val azimuth = Vec3(-sin(angle), cos(angle), 0.0)
            val across = abs(heading dot azimuth)
            val around = 1.0 / (cone.radius * hypot(1.0, slope))
            assertTrue(bound.turning(0.0) >= across * around)
            assertTrue(bound.turning(0.0) < sin(angle) * around)
            assertTrue(-across * across * around in bound.low(0.0)..bound.high(0.0))
        }
    }

    @Test
    fun aShallowCutFollowsTheRingInsteadOfTheTube() {
        val sine = 0.04
        val z = sqrt(1.0 - sine * sine)
        val plane = Plane(Frame.WORLD.copy(origin = Vec3.Z * z))
        val counts = listOf(10.0, 40.0).map { major ->
            val torus = Torus(Frame.WORLD, major, 1.0)
            val radius = major + sine
            val seed = Vec3(radius, 0.0, z)
            val edge = Vec3(major + 2, major + 2, 2.0)
            val trace = assertNotNull(branchNear(torus, plane, seed, Aabb(-edge, edge))).trace
            assertTrue(trace.closed)
            for (p in trace.points) {
                assertEquals(z, p.z, Tolerance.DEFAULT.linear)
                assertEquals(radius, hypot(p.x, p.y), Tolerance.DEFAULT.linear)
            }
            assertTrue(trace.points.size < 2 * PI * radius / (PIECE_BEND * sine))
            trace.points.size
        }
        assertTrue(counts.last() < 4 * counts.first())
    }

    @Test
    fun aLocalCutStopsAtItsRegionHoweverLongTheLoopIs() {
        val sine = 0.04
        val z = sqrt(1.0 - sine * sine)
        val plane = Plane(Frame.WORLD.copy(origin = Vec3.Z * z))
        val half = Vec3(0.01, 0.3, 0.1)
        val counts = listOf(10.0, 1000.0).map { major ->
            val torus = Torus(Frame.WORLD, major, 1.0)
            val seed = Vec3(major + sine, 0.0, z)
            val trace = assertNotNull(branchNear(torus, plane, seed, Aabb(seed - half, seed + half))).trace
            assertTrue(!trace.closed)
            assertTrue(trace.points.minOf { it.y } <= -half.y && trace.points.maxOf { it.y } >= half.y)
            trace.points.size
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun theBoundCoversBothPrincipalDirectionsAndTheirMixtures() {
        val torus = Torus(Frame.WORLD, 3.0, 2.0)
        val angles = (0..8).map { it * PI / 8 }
        for (v in angles) {
            val point = torus.point(Vec2(0.0, v))
            val around = -cos(v) / (torus.major + torus.minor * cos(v))
            val across = -1.0 / torus.minor
            val bound = torus.bendAlong(listOf(Vec3.Y), point, Tolerance.DEFAULT.linear)
            for (angle in angles) {
                val normal = around * cos(angle) * cos(angle) + across * sin(angle) * sin(angle)
                assertTrue(normal in bound.low(angle)..bound.high(angle))
                assertTrue(hypot(around * cos(angle), across * sin(angle)) <= bound.turning(angle))
            }
        }
    }
}
