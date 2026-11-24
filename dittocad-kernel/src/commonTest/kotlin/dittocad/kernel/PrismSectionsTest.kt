package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.PrismSections
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A solid whose walls all run one way between a flat bottom and top is found to be its section carried that far, exactly. */
class PrismSectionsTest {
    /** A plate with one corner rounded and a round hole through it. */
    private val plate = Profile(
        ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(40.0, 0.0)),
                Segment.LineTo(Vec2(40.0, 15.0)),
                Segment.ArcTo(Vec2(35.0, 20.0), Vec2(35.0, 15.0), true),
                Segment.LineTo(Vec2(0.0, 20.0)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        ),
        listOf(ProfileLoop.Round(Vec2(12.0, 10.0), 4.0, counterclockwise = false)),
    )

    private val tilted = Frame(Vec3(5.0, -3.0, 12.0), Vec3(0.6, 0.8, 0.0), Vec3(0.0, 0.0, 1.0))

    @Test
    fun aPlateWithARoundedCornerAndAHoleIsItsSectionCarriedItsThickness() {
        val section = PrismSections.of(Solids.extrude(plate, tilted, 6.0, "P").orThrow()).orThrow()
        assertTrue((section.normal cross tilted.z).length <= 1e-12, "it runs along the plate's normal: ${section.normal}")
        assertEquals(6.0, section.height, 1e-12)
        assertEquals(listOf(2, 5), section.loops.map { it.segments.size }.sorted(), "the hole's two halves, the outside's five pieces")
        val outside = section.loops.single { it.segments.size == 5 }
        val corners = (listOf(outside.start) + outside.segments.map { it.end }).map { section.origin + toWorld(section, it) }
        listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 15.0), Vec2(35.0, 20.0), Vec2(0.0, 20.0)).forEach { expected ->
            val world = tilted.toWorld(Vec3(expected.x, expected.y, 0.0))
            assertTrue(
                corners.any {
                    it.distanceTo(world) <= 1e-9
                } || corners.any { it.distanceTo(world + tilted.z * 6.0) <= 1e-9 },
                "$expected among $corners",
            )
        }
    }

    private fun toWorld(section: dittocad.kernel.construct.PrismSection, p: Vec2): Vec3 =
        section.x * p.x + (section.normal cross section.x) * p.y

    @Test
    fun aWedgeIsAPrismAlongItsWallsAndAConeIsNone() {
        val triangle =
            Profile(
                ProfileLoop.Path(
                    Vec2(0.0, 0.0),
                    listOf(Segment.LineTo(Vec2(10.0, 0.0)), Segment.LineTo(Vec2(0.0, 5.0)), Segment.LineTo(Vec2(0.0, 0.0))),
                ),
            )
        val wedge = Solids.extrude(triangle, Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3(0.0, 0.0, 1.0)), 5.0, "W").orThrow()
        assertEquals(3, PrismSections.of(wedge).orThrow().loops.single().segments.size, "a wedge, its sloping face a wall")
        val cone = Solids.revolve(triangle, Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), 2 * PI, "C").orThrow()
        val refused = assertIs<Outcome.Failed>(PrismSections.of(cone)).failure
        assertTrue("neither flat nor round" in refused.message, refused.message)
    }
}
