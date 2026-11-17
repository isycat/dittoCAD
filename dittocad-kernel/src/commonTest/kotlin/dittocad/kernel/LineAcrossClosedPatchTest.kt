package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TALL = 5.0
private const val LONG = 30.0

/**
 * A line across a tube a file wrote as one piece that runs once round and closes on itself, as a turned surface of one
 * piece is written (cut bench key ring: degree 6 round, 11 along). Where a line crosses a B-spline is found over the
 * surface's parameters, a patch halved across the way it is longer by its corners: round a closed patch the corners
 * lie together, so it was halved the other way alone until its parameters gave out, and every such line was searched
 * by its distance from the surface instead, the whole surface searched at each place along it: 245 lines to one pocket
 * cut in the key ring, two thirds of the 2.5 s the cut took.
 */
class LineAcrossClosedPatchTest {
    /** A drop's outline, one cubic piece that ends where it starts, drawn up [TALL]. */
    private fun drop(): BSplineSurface {
        val outline = listOf(Vec3(0.0, 0.0, 0.0), Vec3(12.0, 9.0, 0.0), Vec3(12.0, -9.0, 0.0), Vec3(0.0, 0.0, 0.0))
        val ends = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        return BSplineSurface(3, 1, ends, listOf(0.0, 0.0, 1.0, 1.0), outline.map { listOf(it, it + Vec3.Z * TALL) })
    }

    @Test
    fun aLineAcrossAPatchThatClosesOnItselfIsFoundOverItsParameters() {
        val drop = drop()
        val lines = listOf(
            Line(Vec3(6.0, -15.0, 2.0), Vec3(0.1, 1.0, 0.05).normalized()) to 2,
            Line(Vec3(-10.0, 1.0, 1.0), Vec3(1.0, 0.02, 0.1).normalized()) to 2,
            Line(Vec3(6.0, -15.0, 2.0), Vec3(1.0, 0.2, 0.0).normalized()) to 0,
        )
        lines.forEach { (line, crossings) ->
            val before = drop.searches
            val met = curveSurfaceContact(line, 0.0, LONG, drop, Tolerance.DEFAULT)
            assertEquals(0L, drop.searches - before, "searches of the whole patch for the line from ${line.origin}")
            assertEquals(crossings, met.parameters.size, "crossings of the line from ${line.origin}")
            met.parameters.forEach { assertTrue(abs(drop.signedDistance(line.point(it))) < 1e-9, "a crossing lies on the drop") }
        }
    }
}
