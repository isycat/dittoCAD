package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.signedDistance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Which side of a surface a curve's points lie, asked of a line or a conic and a surface given by a formula, makes no
 * point to ask it, and a root sought along them boxes no number: a solid's check asks it of every edge near every face,
 * dozens of times an edge, and the points and boxed numbers were a quarter of what the check of the bench's solids made.
 * What is given is what the vector sums gave, to the last bit.
 */
@Alone
class SidesWithoutPointsJvmTest {
    private val frame = Frame(Vec3(1.3, -2.7, 0.4), Vec3(2.0, 1.0, 2.0) / 3.0, Vec3(-2.0, 2.0, 1.0) / 3.0)
    private val curves = listOf(Line(Vec3(0.2, 0.5, -1.0), Vec3(0.6, 0.0, 0.8)), Circle(frame, 3.5), Ellipse(frame, 4.0, 1.5))
    private val surfaces = listOf(Plane(frame), Cylinder(frame, 2.5), Sphere(frame, 3.0), Torus(frame, 4.0, 1.25), Cone(frame, 2.0, 0.3))
    private val ts = (0 until SPREAD).map { -3.0 + 6.0 * it / SPREAD + 0.0137 }

    // The points and distances as the vector sums gave them.
    private fun summed(curve: Any, t: Double): Vec3 = when (curve) {
        is Line -> curve.origin + curve.direction * t
        is Circle -> curve.frame.origin + (curve.frame.x * cos(t) + curve.frame.y * sin(t)) * curve.radius
        is Ellipse -> curve.frame.origin + curve.frame.x * (curve.major * cos(t)) + curve.frame.y * (curve.minor * sin(t))
        else -> error("not a curve here")
    }

    private fun around(f: Frame, u: Double) = f.x * cos(u) + f.y * sin(u)

    private fun summed(surface: Any, uv: Vec2): Vec3 = when (surface) {
        is Plane -> surface.frame.origin + surface.frame.x * uv.x + surface.frame.y * uv.y
        is Cylinder -> surface.frame.origin + around(surface.frame, uv.x) * surface.radius + surface.frame.z * uv.y
        is Sphere -> surface.frame.origin + (around(surface.frame, uv.x) * cos(uv.y) + surface.frame.z * sin(uv.y)) * surface.radius
        is Torus -> surface.frame.origin + around(surface.frame, uv.x) * surface.major +
            (around(surface.frame, uv.x) * cos(uv.y) + surface.frame.z * sin(uv.y)) * surface.minor
        is Cone -> surface.frame.origin + around(surface.frame, uv.x) * (surface.radius + surface.slope * uv.y) + surface.frame.z * uv.y
        else -> error("not a surface here")
    }

    private fun distance(surface: Any, p: Vec3): Double {
        val f = (surface as? Plane)?.frame ?: (surface as? Cylinder)?.frame ?: (surface as? Sphere)?.frame ?: (surface as? Torus)?.frame
            ?: (surface as Cone).frame
        val offset = p - f.origin
        return when (surface) {
            is Plane -> offset dot f.z
            is Cylinder -> (offset - f.z * (offset dot f.z)).length - surface.radius
            is Sphere -> p.distanceTo(f.origin) - surface.radius
            is Torus -> hypot(hypot(offset dot f.x, offset dot f.y) - surface.major, offset dot f.z) - surface.minor
            is Cone -> (hypot(offset dot f.x, offset dot f.y) - (surface.radius + surface.slope * (offset dot f.z))) /
                sqrt(1.0 + surface.slope * surface.slope)
            else -> error("not a surface here")
        }
    }

    @Test
    fun pointsAndSidesAreTheVectorSumsToTheLastBit() {
        val into = DoubleArray(3)
        for (curve in curves) {
            for (t in ts) {
                val expected = summed(curve, t)
                assertEquals(expected, curve.point(t), "$curve at $t")
                curve.pointInto(t, into)
                assertEquals(expected, Vec3(into[0], into[1], into[2]), "$curve at $t, written in")
                for (surface in surfaces) {
                    assertEquals(distance(surface, expected), surface.signedDistance(into[0], into[1], into[2]), "$surface from $expected")
                    assertEquals(distance(surface, expected), surface.signedDistance(expected), "$surface from $expected, a point")
                }
            }
        }
        for (surface in surfaces) {
            for (u in ts) {
                for (v in ts.take(
                    SPREAD / 4,
                )) {
                    assertEquals(summed(surface, Vec2(u, v)), surface.point(Vec2(u, v)), "$surface at $u, $v")
                }
            }
        }
    }

    private fun allocated(): Long =
        (ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean).getThreadAllocatedBytes(Thread.currentThread().id)

    // Every curve's side of every surface at every t, and a root of each along the first stretch it changes side over.
    private fun sides(into: DoubleArray): Double = curves.sumOf { curve -> surfaces.sumOf { surface -> sides(curve, surface, into) } }

    private fun sides(curve: Curve, surface: Surface, into: DoubleArray): Double {
        val side = OfNumber { t ->
            curve.pointInto(t, into)
            surface.signedDistance(into[0], into[1], into[2])
        }
        var sum = 0.0
        for (i in 1 until ts.size) {
            val (a, b) = side(ts[i - 1]) to side(ts[i])
            sum += a
            if ((a < 0.0) != (b < 0.0)) sum += monotoneRoot(side, ts[i - 1], ts[i])
        }
        return sum
    }

    @Test
    fun sidesAndRootsAlongACurveMakeNothing() {
        val into = DoubleArray(3)
        repeat(ROUNDS) { sides(into) }
        val before = allocated()
        sides(into)
        val asked = curves.size * surfaces.size * (ts.size - 1)
        val each = (allocated() - before).toDouble() / asked
        assertTrue(each < BYTES_EACH, "$each bytes for each stretch asked")
    }

    private companion object {
        const val SPREAD = 64
        const val ROUNDS = 200

        /** What a stretch may leave behind: its side asked twice and its root sought; the points and boxes were hundreds. */
        const val BYTES_EACH = 40.0
    }
}
