package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TaperedRims
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ShallowConeWallTest {
    private val t = 0.5
    private val fit = Tolerance.DEFAULT
    private val inner = 4.0
    private val outer = 12.0
    private val depth = 4.0

    private fun ring(rise: Double): Body {
        val section = listOf(Vec2(inner, 0.0), Vec2(outer, 0.0), Vec2(outer, depth + rise), Vec2(inner, depth))
        val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile.polygon(section), side, axis, 2 * PI, "ring").orThrow()
    }

    @Test
    fun theCavityEndsOneWallThicknessShortOfTheWholeSlopingFace() {
        for (rise in listOf(-0.1, -0.2)) {
            val part = ring(rise)
            val bottom = part.faces.single { it.surface is Plane }
            val shell = assertNotNull(DeMorganShell.hollow(part, t, setOf(bottom.name), "shell", fit))
            val slope = rise / (outer - inner)
            val height = depth - t * hypot(1.0, slope) - inner * slope
            fun volume(r: Double) = PI * r * r * (height + 2.0 * r * slope / 3.0)
            val cavity = volume(outer - t) - volume(inner + t)
            assertNear(cavity, checkedProperties(part).volume - checkedProperties(shell).volume)
        }
    }

    @Test
    fun aSectionWithBothRimsClearOfTheAxisNeedsNoNeighbours() {
        val part = ring(-0.1)
        val cone = part.faces.map { it.surface }.filterIsInstance<Cone>().single()
        val scale = hypot(1.0, cone.slope)
        val ends = listOf(inner, outer).map { r -> Vec2(r, (r - cone.radius) / cone.slope) }.sortedBy { it.y }
        val (a, b) = ends
        val back = t / 4
        val outside = Vec2(back * scale, 0.0)
        val clipped = listOf(Vec2(0.0, a.y), a + outside, b + outside, Vec2(0.0, b.y))
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val body = Body(part.faces + others)
            var seen = 0
            val rims = TaperedRims(emptySet(), fit) { edge ->
                seen++
                body.facesOn(edge)
            }
            val section = assertNotNull(rims.normalSection(cone, clipped, t))
            val points = (section.outer as ProfileLoop.Path).segments.map { it.end }
            assertTrue(points.all { it.x > 0.0 })
            for (rim in ends) {
                val near = points.filter { it.distanceTo(rim) <= t + fit.linear }
                assertEquals(2, near.size)
                assertNear(t, near.maxOf { it.distanceTo(rim) })
                assertNear(back, near.minOf { it.distanceTo(rim) })
            }
            seen
        }
        assertEquals(listOf(0, 0), counts)
    }
}
