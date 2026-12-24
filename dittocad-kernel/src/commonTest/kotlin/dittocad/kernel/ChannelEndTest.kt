package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.ChannelEnd
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ChannelEndTest {
    private val fit = Tolerance.DEFAULT
    private val t = 0.5

    private fun channel(): Body {
        val blank = box(14.0, 4.0, 10.0, Vec3(-4.0, -3.0, -5.0))
        val bore = cylinder(5.0, 12.0, Frame.WORLD.copy(origin = Vec3(8.0, 4.0, -6.0)))
        val stock = Booleans.subtract(blank, bore).orThrow()
        val start = Vec2(-2.0, 2.0)
        val shape = listOf(
            Segment.ArcTo(Vec2(0.0, 0.0), Vec2(0.0, 2.0), true),
            Segment.LineTo(Vec2(9.0, 0.0)),
            Segment.LineTo(Vec2(9.0, 3.0)),
            Segment.LineTo(Vec2(-2.0, 3.0)),
            Segment.LineTo(start),
        )
        val cutter = Solids.extrude(Profile(ProfileLoop.Path(start, shape)), Frame.WORLD, 6.0, "cut").orThrow()
        return Booleans.subtract(stock, cutter).orThrow()
    }

    private fun strip(radius: Double, centre: Double): Double {
        val r = radius + t
        fun area(y: Double) = (y * sqrt(r * r - y * y) + r * r * asin(y / r)) / 2
        return area(centre + t) - area(centre + t - 1.0)
    }

    @Test
    fun theEndReachesBothDisplacedArcsAndTheDisplacedFloor() {
        val stock = channel()
        val end = stock.faces.single { it.surface is Plane && abs(it.bounds.min.z) < fit.linear && abs(it.bounds.max.z) < fit.linear }
        val floor = stock.facesBeside(end).single { it.surface is Plane && abs(it.bounds.min.y) < fit.linear }
        assertNull(ChannelEnd(stock, setOf(floor.name), t, fit).tool(end, "open"))
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(stock.faces + boxes)
            var seen = 0
            val tool = ChannelEnd(body, emptySet(), t, fit).tool(end, "wall") { edge ->
                seen++
                body.facesOn(edge)
            }
            val made = assertNotNull(tool)
            assertNear(-t, made.bounds.min.y)
            assertNear(1.0 - t, made.bounds.max.y)
            assertNear(t * (8.0 + strip(2.0, 2.0) - strip(5.0, 4.0)), checkedProperties(made).volume)
            seen
        }
        assertEquals(listOf(4, 4), counts)
    }
}
