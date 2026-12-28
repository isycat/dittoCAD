package dittocad.kernel

import dittocad.kernel.boolean.BooleanKind
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FilletEndWallTest {
    private fun ledge(x: Double): Body {
        val start = Vec2(0.0, -2.0)
        val profile = ProfileLoop.Path(
            start,
            listOf(
                Segment.LineTo(Vec2(12.0, -2.0)),
                Segment.LineTo(Vec2(12.0, 0.0)),
                Segment.LineTo(Vec2(x + 1.0, 0.0)),
                Segment.ArcTo(Vec2(x, 1.0), Vec2(x + 1.0, 1.0), false),
                Segment.LineTo(Vec2(x, 3.5)),
                Segment.ArcTo(Vec2(x - 1.5, 5.0), Vec2(x - 1.5, 3.5), true),
                Segment.LineTo(Vec2(0.0, 5.0)),
                Segment.LineTo(start),
            ),
        )
        return Solids.extrude(Profile(profile), Frame.WORLD, 16.0, "ledge").orThrow()
    }

    private fun clipped(x: Double, upper: Double): Body {
        val start = Vec2(-1.0, 1.0)
        val line = buildList {
            add(Segment.LineTo(Vec2(7.0, 1.0)))
            add(Segment.ArcTo(Vec2(10.0, 4.0), Vec2(7.0, 4.0), true))
            add(Segment.LineTo(Vec2(10.0, 15.0 - upper)))
            if (upper > 0) add(Segment.ArcTo(Vec2(10.0 - upper, 15.0), Vec2(10.0 - upper, 15.0 - upper), true))
            add(Segment.LineTo(Vec2(-1.0, 15.0)))
            add(Segment.LineTo(start))
        }
        val tool = Solids.extrude(Profile(ProfileLoop.Path(start, line)), Frame(Vec3.Y * 7.0, Vec3.X, Vec3.Z), 11.0, "tool").orThrow()
        return Booleans.apply(BooleanKind.INTERSECTION, ledge(x), tool).orThrow()
    }

    private fun withoutUpperRound(body: Body): Body {
        val round = Rounds.withSwept(body).single { abs(it.radius - 4.0) < Tolerance.DEFAULT.linear }
        return Rounds.remove(body, round.chain).orThrow()
    }

    @Test
    fun deletingTheCrossingRoundKeepsBothLedgeWalls() {
        for (x in listOf(7.5, 8.0, 8.5)) {
            val expected = clipped(x, 0.0)
            val actual = withoutUpperRound(clipped(x, 4.0))
            val properties = expected.properties
            assertSolid(actual, properties.volume, properties.area, expected.faces.size)
            val ledge = { b: Body -> b.faces.map { it.name }.filter { it.value.startsWith("ledge.") }.toSet() }
            assertEquals(ledge(expected), ledge(actual))
        }
    }

    @Test
    fun unrelatedBoxesAddNoSupportEdges() {
        val part = clipped(8.0, 4.0)
        fun checks(count: Int): Long {
            val boxes = List(count) { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it") }
            val combined = Body(part.faces + boxes.flatMap { it.faces })
            val before = RoundWork.supportEdges
            val made = withoutUpperRound(combined)
            assertEquals(combined.faces.size - 1, made.faces.size)
            return RoundWork.supportEdges - before
        }
        val small = checks(10)
        assertTrue(small > 0)
        assertEquals(small, checks(1000))
    }
}
