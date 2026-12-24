package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TaperedRims
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SplitCountersinkTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5

    private fun split(): Body {
        val section = listOf(Vec2(6.0, -2.0), Vec2(12.0, -2.0), Vec2(12.0, 3.0), Vec2(8.0, 3.0), Vec2(8.0, 0.0))
        val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val part = Solids.revolve(Profile.polygon(section), side, axis, 2 * PI, "hub").orThrow()
        return Booleans.subtract(part, box(15.0, 30.0, 4.0, Vec3(0.0, -15.0, 0.0))).orThrow()
    }

    @Test
    fun aCountersinkMeetingBothAPlaneAndATubeStopsAtTheOffsetTube() {
        val part = split()
        val taper = part.faces.single { it.surface is Cone }
        val tube = part.faces.single { (it.surface as? Cylinder)?.let { side -> abs(side.radius - 8.0) <= fit.linear } == true }
        val cone = taper.surface as Cone
        val low = (Vec3.Z * -2.0 - cone.frame.origin) dot cone.frame.z
        val high = (Vec3.ZERO - cone.frame.origin) dot cone.frame.z
        val span = minOf(low, high)..maxOf(low, high)
        fun end(y: Double): List<Vec2> {
            val r = cone.radius + cone.slope * y
            return listOf(Vec2(r, y), Vec2(r + wall * sqrt(2.0), y))
        }
        val outline = end(span.start) + end(span.endInclusive).asReversed()
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val group = Body(part.faces + far)
            var seen = 0
            val rims = TaperedRims(emptySet(), fit) { group.facesOn(it).also { seen++ } }
            val result = rims.joined(taper, span, outline, wall)
            val band = result.filter { abs(it.x - 8.5) <= fit.linear }
            assertEquals(2, band.size)
            val heights = band.map { cone.frame.origin.z + it.y * cone.frame.z.z }
            assertEquals(wall * (1.0 - sqrt(2.0)), heights.min(), fit.linear)
            assertEquals(0.0, heights.max(), fit.linear)
            val opened = TaperedRims(setOf(tube.name), fit, group::facesOn)
            assertEquals(outline, opened.joined(taper, span, outline, wall))
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
