package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FilletAcrossFlankTest {
    private val rim = 15.0
    private val groove = 0.3
    private val radius = 0.5
    private val width = 0.25
    private val root = groove / sqrt(2.0)
    private val lip = Vec2(width, sqrt(rim * rim - width * width))
    private val centre = Vec2(0.0, lip.y - width + 2 * root)
    private val y = ((rim - radius) * (rim - radius) + centre.y * centre.y - (radius + groove) * (radius + groove)) / (2 * centre.y)
    private val ball = Vec2(sqrt((rim - radius) * (rim - radius) - y * y), y)

    private fun disc(height: Double, rounded: Boolean): Body {
        val join = centre + Vec2(root, -root)
        val start = if (rounded) ball * (rim / (rim - radius)) else lip
        val first = if (rounded) {
            Segment.ArcTo(centre + (ball - centre) * (groove / (groove + radius)), ball, true)
        } else {
            Segment.LineTo(join)
        }
        val origin = Vec2(0.0, 0.0)
        val outline = ProfileLoop.Path(
            start,
            listOf(
                first,
                Segment.ArcTo(Vec2(-root, join.y), centre, false),
                Segment.LineTo(Vec2(-width, lip.y)),
                Segment.ArcTo(Vec2(0.0, -rim), origin, true),
                Segment.ArcTo(start, origin, true),
            ),
        )
        return Solids.extrude(Profile(outline), Frame.WORLD, height, "disc").orThrow()
    }

    @Test
    fun aBallCanRollOnTheOutsideOfASmallerGroove() {
        fun work(height: Double): Long {
            val source = disc(height, false)
            val picked = source.edges.single { it.curve is Line && abs(it.midpoint.x - width) < Tolerance.DEFAULT.linear }
            val before = BlendWork.balls
            val result = Blends.filletMade(source, listOf(picked), radius, "round").orThrow()
            val count = BlendWork.balls - before
            assertEquals(emptyList(), BodyCheck.findings(result))
            assertTrue(result.faces.any { abs(((it.surface as? Cylinder)?.radius ?: 0.0) - radius) < Tolerance.DEFAULT.linear })
            assertEquals(disc(height, true).properties.volume, result.properties.volume, Tolerance.DEFAULT.linear * rim * height)
            return count
        }
        val count = work(10.0)
        assertTrue(count > 0)
        assertEquals(count, work(1000.0))
    }
}
