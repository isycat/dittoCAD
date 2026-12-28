package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Lofts
import dittocad.kernel.construct.Profile
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LoftWaistTest {
    private val tol = Tolerance.DEFAULT
    private val axis = Frame.fromZ(Vec3(31.0, -17.0, 5.0), Vec3(1.0, -2.0, 3.0))

    @Test
    fun tiltedSectionsKeepTheirRadiiAndOneTangentAtEachJoin() {
        val heights = listOf(0.0, 10.0, 14.0, 21.0)
        val sizes = listOf(10.0, 12.0, 22.0, 22.0)
        for (scale in listOf(0.1, 10.0)) {
            for (radii in listOf(sizes, sizes.reversed())) {
                val levels = heights.map { it * scale }
                val widths = radii.map { it * scale }
                val wall = loft(levels, widths)
                val seams = wall.knotsU.distinct()
                for (u in seams + seams.zipWithNext { a, b -> (a + b) / 2 }) {
                    checkSection(wall, u, levels, widths)
                }
            }
        }
    }

    @Test
    fun unequalIntervalsOnOneConeKeepTheFrustumVolume() {
        val heights = listOf(0.0, 1.0, 4.0, 10.0)
        val radii = heights.map { 3.0 + it / 2 }
        val body = makeBody(heights, radii)
        val a = radii.first()
        val b = radii.last()
        val expected = PI * heights.last() * (a * a + a * b + b * b) / 3
        assertEquals(expected, MassProperties.of(body).volume, tol.linear * PI * b * b)
    }

    private fun loft(heights: List<Double>, radii: List<Double>): BSplineSurface =
        makeBody(heights, radii).faces.map { it.surface }.filterIsInstance<BSplineSurface>().single()

    private fun makeBody(heights: List<Double>, radii: List<Double>): Body {
        val sections = heights.mapIndexed { i, h ->
            val frame = axis.copy(origin = axis.origin + axis.z * h)
            LoftSection.Planar(Profile.circle(radii[i]), frame)
        }
        val body = Lofts.loft(sections, "round").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(body, tol))
        return body
    }

    private fun checkSection(wall: BSplineSurface, u: Double, heights: List<Double>, radii: List<Double>) {
        val direction = if (radii.last() > radii.first()) 1.0 else -1.0
        val params = heights.map { it / heights.last() }
        params.forEachIndexed { index, v ->
            val uv = Vec2(u, v)
            val point = wall.point(uv)
            assertEquals(heights[index], axis.toLocal(point).z, tol.linear)
            assertEquals(radii[index], axis.offAxis(point), tol.linear)
            if (index != 0 && index != params.lastIndex) {
                val incoming = wall.curved(uv, beforeV = true).dv
                val outgoing = wall.curved(uv).dv
                assertTrue(incoming.distanceTo(outgoing) <= tol.linear)
            }
        }
        val radial = (wall.point(Vec2(u, 0.0)) - axis.origin).normalized()
        fun slope(v: Double) = direction * (wall.curved(Vec2(u, v)).dv dot radial)
        params.zipWithNext().forEach { (a, b) ->
            // The radial derivative on a cubic span is quadratic, so its minimum is at an end or the vertex.
            val start = slope(a)
            val end = slope(b)
            val quadratic = 2 * (start + end - 2 * slope((a + b) / 2))
            val linear = end - start - quadratic
            assertTrue(minOf(start, end) >= -tol.linear)
            if (quadratic > 0) {
                val at = -linear / (2 * quadratic)
                if (at in 0.0..1.0) assertTrue(slope(a + (b - a) * at) >= -tol.linear)
            }
        }
    }
}
