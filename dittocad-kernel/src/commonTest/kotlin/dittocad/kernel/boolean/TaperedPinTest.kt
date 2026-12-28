package dittocad.kernel.boolean

import dittocad.kernel.box
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withEdges
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TaperedPinTest {
    private val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    private val precision = Tolerance.DEFAULT

    private fun pin(shift: Double): Body {
        val rim = listOf(
            Vec2(0.0, -4.5),
            Vec2(0.8, -4.5),
            Vec2(1.0, -4.3),
            Vec2(1.0, 4.3),
            Vec2(0.8, 4.5),
            Vec2(0.0, 4.5),
        )
        val frame = Frame(Vec3.X * shift, Vec3.X, Vec3.Y)
        return Solids.revolve(Profile.polygon(rim), frame, axis, TWO_PI, "pin").orThrow()
    }

    private fun sleeve(count: Int): Body {
        val wall = Profile.rectangle(2.0, 9.0016, Vec2(1.0, -4.5008))
        val stock = Solids.revolve(wall, Frame.WORLD, axis, TWO_PI, "sleeve").orThrow()
        val edge = stock.edges.first { (it.curve as? Circle)?.radius == 1.0 }
        val loose = Edge((edge.curve as Circle).copy(radius = 1.0005), edge.start, edge.end, edge.startVertex, edge.endVertex)
        val changes = mapOf(edge to (loose to false))
        val remote = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * i), "other$i") }
        return Body(stock.faces.map { it.withEdges(changes) } + remote.flatMap { it.faces })
    }

    @Test
    fun onlyTheNearbyBoreBoundsThePin() {
        val pin = pin(0.0)
        val counts = listOf(10, 1000).map { count ->
            val sleeve = sleeve(count)
            var seen = 0
            assertTrue(seatedPin(pin, sleeve, precision.meeting(pin, sleeve)) { seen++ })
            assertTrue(Booleans.intersect(pin, sleeve).orThrow().isEmpty)
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aPinMovingSidewaysCutsTheWall() {
        val pin = pin(0.2)
        val sleeve = sleeve(0)
        assertFalse(seatedPin(pin, sleeve, precision.meeting(pin, sleeve)))
        val hit = Booleans.intersect(pin, sleeve).orThrow()
        assertTrue(BodyCheck.findings(hit, precision.over(hit)).isEmpty())
        assertTrue(MassProperties.of(hit).volume > 0.0)
    }
}
