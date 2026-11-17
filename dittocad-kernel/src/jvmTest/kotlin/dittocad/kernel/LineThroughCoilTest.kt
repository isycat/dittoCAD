package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A line through a coiled B-spline surface meets it only where it lies on it. Between two turns of a coil the signed
 * distance jumps from one sheet to the next, which was taken for a meeting half a millimetre off the surface, so a ray
 * counting its crossings told a point inside a solid to lie outside (seen on a spring seat of seven turns).
 */
class LineThroughCoilTest {
    /** A band from radius 3 to 6 about z, rising [PITCH] a turn for [TURNS] turns, its control points on the helices. */
    private val coil = run {
        val points = POINTS_A_TURN * TURNS
        val knots = List(DEGREE) { 0.0 } + (0..points - DEGREE).map { it.toDouble() / (points - DEGREE) } + List(DEGREE) { 1.0 }
        val row = { radius: Double ->
            (0 until points).map { i ->
                val angle = 2 * PI * TURNS * i / (points - 1)
                Vec3(radius * cos(angle), radius * sin(angle), PITCH * angle / (2 * PI))
            }
        }
        BSplineSurface(1, DEGREE, listOf(0.0, 0.0, 1.0, 1.0), knots, listOf(row(INNER), row(OUTER)))
    }

    @Test
    fun aLineMeetsACoilOnlyWhereItLiesOnIt() {
        val through = listOf(
            Line(Vec3(4.5, 0.3, -5.0), Vec3(0.0, 0.0, 1.0)),
            Line(Vec3(-7.75, -2.5, -3.0), Vec3(0.5773, 0.2113, 0.7887).normalized()),
        )
        // Rays beside the band's rims pass where the distance runs on past them in the tangent plane.
        val rays = through + listOf(
            Line(Vec3(6.3, 0.2, -5.0), Vec3(0.0, 0.0, 1.0)),
            Line(Vec3(2.7, 0.2, -5.0), Vec3(0.0, 0.0, 1.0)),
            Line(Vec3(6.5, -3.0, -2.0), Vec3(-0.1, 0.3, 1.0).normalized()),
            Line(Vec3(-9.0, 0.4, 1.0), Vec3(1.0, 0.0, 0.15).normalized()),
        )
        listOf(Tolerance.DEFAULT, Tolerance(FILE_ACCURACY)).forEach { tolerance ->
            rays.forEach { ray ->
                val met = curveSurfaceContact(ray, 0.0, REACH, coil, tolerance).parameters
                if (ray in through) assertTrue(met.isNotEmpty(), "the ray passes through the coil")
                met.forEach { t ->
                    val at = ray.point(t)
                    val off = coil.point(coil.parameters(at)).distanceTo(at)
                    assertTrue(off <= tolerance.linear, "met at $t, $off mm off the surface (tolerance ${tolerance.linear})")
                }
            }
        }
    }

    private companion object {
        const val DEGREE = 3
        const val TURNS = 7
        const val POINTS_A_TURN = 12
        const val PITCH = 2.0
        const val INNER = 3.0
        const val OUTER = 6.0
        const val REACH = 40.0
        const val FILE_ACCURACY = 0.01
    }
}
