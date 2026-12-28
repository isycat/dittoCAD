package dittocad.kernel.boolean

import dittocad.kernel.box
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.withEdges
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BallSeatTest {
    private val tilt = PI / 180
    private val axis = Vec3(sin(tilt), 0.0, -cos(tilt))

    private fun turn(first: Vec2, path: List<Segment>, x: Vec3, name: String): Body = Solids.revolve(
        Profile(ProfileLoop.Path(first, path)),
        Frame(Vec3.ZERO, x, axis),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        name,
    ).orThrow()

    private fun ball(): Body {
        val rim = sqrt(3.5 * 3.5 - 3.0 * 3.0)
        val start = Vec2(1.5, -3.0)
        val path = listOf(
            Segment.LineTo(Vec2(rim, -3.0)),
            Segment.ArcTo(Vec2(rim, 3.0), Vec2(0.0, 0.0), true),
            Segment.LineTo(Vec2(1.5, 3.0)),
            Segment.LineTo(start),
        )
        return turn(start, path, -Vec3.Y, "ball")
    }

    private fun seat(height: Double): Body {
        val start = Vec2(1.8, height)
        val path = listOf(
            Segment.LineTo(Vec2(5.0, height)),
            Segment.LineTo(Vec2(5.0, 5.0)),
            Segment.LineTo(Vec2(1.5, 5.0)),
            Segment.LineTo(Vec2(1.5, height + 0.3)),
            Segment.ArcTo(start, Vec2(1.8, height + 0.3), true),
        )
        return turn(start, path, Vec3(cos(tilt), 0.0, sin(tilt)), "seat")
    }

    private fun remote(i: Int): Body {
        val block = box(1.0, 1.0, 1.0, Vec3(20.0 + 2.0 * i, 0.0, 0.0), "remote$i")
        val edge = block.edges.first()
        val loose = Edge(edge.curve, edge.start + 0.0009, edge.end, edge.startVertex, edge.endVertex)
        val changes = mapOf(edge to (loose to false))
        return Body(block.faces.map { it.withEdges(changes) })
    }

    @Test
    fun aLooseEdgeAwayFromTheBallDoesNotCloseTheSeat() {
        val ball = ball()
        val seat = seat(3.0)
        assertTrue(Booleans.intersect(seat, ball).orThrow().isEmpty)
        val counts = listOf(10, 1000).map { count ->
            val arm = Body(seat.faces + List(count, ::remote).flatMap { it.faces })
            assertTrue(arm.fit > Tolerance.DEFAULT.linear)
            val before = BooleanWork.pairs
            val edges = BooleanWork.edgePairs
            assertTrue(Booleans.intersect(arm, ball).orThrow().isEmpty)
            assertTrue(Booleans.intersect(ball, arm).orThrow().isEmpty)
            (BooleanWork.pairs - before) to (BooleanWork.edgePairs - edges)
        }
        assertTrue(counts.first().first > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aSeatThatEntersTheBallStillInterferes() {
        val ball = ball()
        val seat = seat(2.8)
        val arm = Body(seat.faces + remote(0).faces)
        val expected = Booleans.intersect(seat, ball).orThrow()
        val result = Booleans.intersect(arm, ball).orThrow()
        assertTrue(!result.isEmpty)
        assertTrue(BodyCheck.findings(result).isEmpty())
        assertEquals(MassProperties.of(expected).volume, MassProperties.of(result).volume, Tolerance.DEFAULT.linear)
    }
}
