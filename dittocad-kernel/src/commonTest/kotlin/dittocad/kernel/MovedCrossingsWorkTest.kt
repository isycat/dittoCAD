package dittocad.kernel

import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.ShiftMove
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MovedCrossingsWorkTest {
    @Test
    fun raisingAPolygonLooksOnlyAtEdgesWhoseBoxesMeet() {
        val sides = 300
        val points = List(sides) { i ->
            val angle = 2 * PI * i / sides
            Vec2(20.0 * cos(angle), 20.0 * sin(angle))
        }
        val work = listOf(10, 1000).map { count ->
            val stock = Solids.extrude(Profile.polygon(points), Frame.WORLD, 10.0, "part").orThrow()
            val away = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.Z * (12.0 + it * 2.0), "away$it").faces }
            val body = Body(stock.faces + away)
            val top = FaceName("part.top")
            val fit = Tolerance.DEFAULT
            val move = ShiftMove(setOf(top), Vec3.Z * 0.5, fit, body.bounds.size.length)
            val before = MoveWork.crossingPairs
            val raised = Resurfacing(body, move, fit).result()
            val pairs = MoveWork.crossingPairs - before
            val rim = checkNotNull(raised.faceCalled(top)).edges
            assertEquals(sides, rim.size)
            rim.forEach { assertEquals(10.5, it.midpoint.z, fit.linear) }
            assertTrue(away.all { raised.faceCalled(it.name) === it })
            // Each top edge and upright meets only itself and its two neighbours on each of its two faces.
            assertTrue(pairs in 1L..2L * sides * 2 * 3, "$pairs candidate pairs")
            pairs
        }
        assertEquals(work.first(), work.last())
    }
}
