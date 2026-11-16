package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertTrue

/** Not a multiple of the samples a search starts from, so the points asked for lie between them. */
private const val STEPS = 97
private const val FOUND = 1e-9
private const val TALL = 2.3

/**
 * A cubic whose last two control points are one, or its first two, as a drawing program writes a curve with no handle
 * at an end: it comes to rest there, its slope nothing. A search for the nearest point that began at that end stayed
 * there, having no slope to go by, and every point of the last sixth of the curve was found at its end; the same along
 * the whole side of the surface the curve sweeps (the walls of a key in a public parts library, their edges reported
 * as lying up to 0.007 mm off them).
 */
class RestingSideTest {
    private val handle = Vec3(4.0, 3.0, 0.0)
    private val ends = Vec3(0.0, 0.0, 0.0) to Vec3(8.0, 0.0, 0.0)
    private val knots = List(4) { 0.0 } + List(4) { 1.0 }

    /** Resting where it ends, and resting where it starts. */
    private val curves =
        listOf(
            BSplineCurve(3, knots, listOf(ends.first, handle, ends.second, ends.second)),
            BSplineCurve(3, knots, listOf(ends.first, ends.first, handle, ends.second)),
        )

    @Test
    fun everyPointOfACurveThatRestsAtAnEndIsFoundWhereItIs() = curves.forEach { curve ->
        (0..STEPS).map { curve.point(it.toDouble() / STEPS) }.forEach { p ->
            val found = curve.point(curve.parameter(p))
            assertTrue(found.distanceTo(p) <= FOUND, "$p of the curve is found at $found")
        }
    }

    @Test
    fun everyPointOfASurfaceThatRestsAlongASideIsFoundWhereItIs() = curves.forEach { curve ->
        val wall = BSplineSurface(3, 1, knots, listOf(0.0, 0.0, TALL, TALL), curve.points.map { listOf(it, it + Vec3.Z * TALL) })
        listOf(
            wall to { u: Double, v: Double ->
                Vec2(u, v)
            },
            wall.transposed() to { u: Double, v: Double -> Vec2(v, u) },
        ).forEach { (surface, at) ->
            (0..STEPS).map { surface.point(at(it.toDouble() / STEPS, TALL * ((it * 7) % STEPS) / STEPS)) }.forEach { p ->
                val found = surface.point(surface.parameters(p))
                assertTrue(found.distanceTo(p) <= FOUND, "$p of the surface is found at $found")
            }
        }
    }
}
