package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TurnedSections
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A solid every face of which turns about one axis is found to be its half section turned, exactly. */
class TurnedSectionsTest {
    /** [loop] turned a whole turn about the world's x axis, its points read as along the axis and out from it. */
    private fun turned(loop: ProfileLoop.Path) =
        Solids.revolve(Profile(loop), Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), 2 * PI, "F1").orThrow()

    private fun corners(loop: ProfileLoop.Path): List<Vec2> = listOf(loop.start) + loop.segments.map { it.end }

    /** [found] holds the points [expected] does, each to 1e-9 mm. */
    private fun assertSameCorners(expected: List<Vec2>, found: List<Vec2>) = assertTrue(
        found.size == expected.size && expected.all { e -> found.any { (it - e).length <= 1e-9 } },
        "expected $expected, found $found",
    )

    /** A shaft: a chamfered end, a step down with a rounded foot, a domed end, the axis closing it. */
    private val shaft = ProfileLoop.Path(
        Vec2(0.0, 0.0),
        listOf(
            Segment.LineTo(Vec2(0.0, 9.0)),
            Segment.LineTo(Vec2(1.0, 10.0)),
            Segment.LineTo(Vec2(30.0, 10.0)),
            Segment.LineTo(Vec2(30.0, 7.0)),
            Segment.ArcTo(Vec2(31.0, 6.0), Vec2(31.0, 7.0), true),
            Segment.LineTo(Vec2(60.0, 6.0)),
            Segment.ArcTo(Vec2(66.0, 0.0), Vec2(60.0, 0.0), false),
            Segment.LineTo(Vec2(0.0, 0.0)),
        ),
    )

    @Test
    fun aShaftOfFlatRoundConicalRingAndBallFacesIsItsHalfSection() {
        val section = TurnedSections.of(turned(shaft)).orThrow()
        assertTrue((section.axis cross Vec3.X).length <= 1e-12, "the axis is the shaft's: ${section.axis}")
        assertEquals(shaft.segments.size, section.loop.segments.size, "one piece a face, and one along the axis")
        val found = corners(section.loop).map { p -> Vec2(section.origin.x + section.axis.x * p.x, p.y) }
        assertSameCorners(corners(shaft).distinct(), found.distinct())
        assertEquals(2, section.loop.segments.count { it is Segment.ArcTo }, "the rounded foot and the dome")
    }

    @Test
    fun aTubeClearOfTheAxisIsOneLoopAndABoxIsRefused() {
        val tube = ProfileLoop.Path(
            Vec2(0.0, 3.0),
            listOf(
                Segment.LineTo(Vec2(20.0, 3.0)),
                Segment.LineTo(Vec2(20.0, 8.0)),
                Segment.LineTo(Vec2(0.0, 8.0)),
                Segment.LineTo(Vec2(0.0, 3.0)),
            ),
        )
        val section = TurnedSections.of(turned(tube)).orThrow()
        assertEquals(4, section.loop.segments.size)
        assertTrue(corners(section.loop).all { it.y == 3.0 || it.y == 8.0 }, "exact radii: ${corners(section.loop)}")
        val box = Solids.box(Vec3(10.0, 10.0, 10.0), "B").orThrow()
        val refused = assertIs<Outcome.Failed>(TurnedSections.of(box)).failure
        assertTrue("turns about no axis" in refused.message, refused.message)
    }

    @Test
    fun aConeAboutItsAxisTurnedRoundIsTheSameCone() {
        val cone = Cone(Frame.WORLD, 5.0, 0.25)
        val turnedRound = Cone(Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3(0.0, -1.0, 0.0)), 5.0, -0.25)
        val at = cone.point(Vec2(1.0, 4.0))
        assertTrue(cone.coincidesWith(turnedRound, Tolerance.DEFAULT, at) && turnedRound.coincidesWith(cone, Tolerance.DEFAULT, at))
        assertTrue(!cone.coincidesWith(Cone(Frame.WORLD, 5.0, -0.25), Tolerance.DEFAULT, cone.point(Vec2(1.0, 0.0))))
    }
}
