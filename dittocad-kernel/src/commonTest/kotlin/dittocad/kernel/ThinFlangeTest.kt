package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.hollowUnderFlange
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ThinFlangeTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5
    private val radius = 5.0

    private fun collar() = ProfileLoop.Path(
        Vec2(2.1, -1.0),
        listOf(
            Segment.LineTo(Vec2(4.9, -1.0)),
            Segment.LineTo(Vec2(radius, -0.9)),
            Segment.LineTo(Vec2(radius, -0.1)),
            Segment.LineTo(Vec2(4.9, 0.0)),
            Segment.LineTo(Vec2(4.3, 0.0)),
            Segment.ArcTo(Vec2(4.0, 0.3), Vec2(4.3, 0.3), false),
            Segment.LineTo(Vec2(4.0, 1.0)),
            Segment.ArcTo(Vec2(3.0, 2.0), Vec2(3.0, 1.0), true),
            Segment.LineTo(Vec2(2.1, 2.0)),
            Segment.LineTo(Vec2(2.0, 1.9)),
            Segment.LineTo(Vec2(2.0, -0.9)),
            Segment.LineTo(Vec2(2.1, -1.0)),
        ),
    )

    private fun wheel() = Solids.revolve(
        Profile(collar()),
        Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        "hub",
    ).orThrow()

    @Test
    fun theParallelWallsLeaveOnlyTheHollowInTheNeck() {
        val body = wheel()
        val before = checkedProperties(body).volume
        for (i in listOf(1, 2, 3, 4, 9, 11)) {
            val opening = FaceName("hub.side$i")
            val result = Shells.shell(body, wall, setOf(opening), "hollow").orThrow()

            // The meridian consists of a 2.5 bore, two quarter circles of radii 0.8 and 0.5 and a straight of length 0.7.
            assertEquals(39.731509982448, before - checkedProperties(result).volume, fit.linear * radius * radius)
            assertEquals(2, result.shells.size)
        }
    }

    @Test
    fun aFlangeReadsOnlyItsOwnRings() {
        val body = wheel()
        val known = body.faces.toSet()

        fun reads(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(2 * radius, 2.0 * it, 0.0), "box$it") }
            val group = Body(body.faces + others.flatMap { it.faces })
            var hits = 0
            val made = hollowUnderFlange(body, FaceName("hub.side2"), wall, "hollow", fit) { face ->
                check(face in known)
                hits++
                group.facesBeside(face)
            }
            val volume = checkedProperties(assertNotNull(made)).volume
            assertEquals(39.731509982448, body.properties.volume - volume, fit.linear * radius * radius)
            check(hits > 0)
            return hits
        }
        assertEquals(reads(10), reads(1000))
    }

    @Test
    fun aThinnerWallLeavesAnOpeningInTheRim() {
        val body = wheel()
        val land = FaceName("hub.side2")
        assertNull(hollowUnderFlange(body, land, wall / 2, "hollow", fit))
        assertNull(hollowUnderFlange(body, FaceName("hub.side10"), wall, "hollow", fit))
    }
}
