package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.grownInPlace
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * A fillet between a floor and a wall whose end stands over faces that lean in under the floor's edge, a narrow one and
 * a wide one beside it: made larger, its end passes the narrow one whole and comes to the middle of the wide one's edge.
 */
class FilletGrownInPlaceTest {
    @Test
    fun aFilletMadeLargerRunsItsEndPastANarrowFace() {
        val body = undercut()
        val round = body.faces.single { it.surface is Cylinder }
        val made = assertNotNull(Rounds.grownInPlace(body, setOf(round.name), LARGE))
        assertEquals(body.faces.size, made.faces.size)
        assertEquals(LARGE, (made.facesCalled(round.name).single().surface as Cylinder).radius)
        val gained = (LARGE * LARGE - SMALL * SMALL) * (1 - PI / 4) * LONG
        assertNear(gained, checkedProperties(made).volume - checkedProperties(body).volume, 1e-7, "what the larger fillet adds:")
    }

    @Test
    fun aSmallerSizeIsNotMadeThisWay() {
        val body = undercut()
        assertNull(Rounds.grownInPlace(body, setOf(body.faces.single { it.surface is Cylinder }.name), SMALL / 2))
    }

    /** The corner with its fillet, the end under the floor cut back at two slants from the floor's own edge. */
    private fun undercut(): Body {
        val floor = Solids.box(Vec3(WIDE, WALL, LONG), "f", Frame(Vec3(0.0, -WALL, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val wall = Solids.box(Vec3(WALL, 2 * WIDE, LONG), "w", Frame(Vec3(-WALL, -WALL, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val corner = Booleans.union(floor, wall).orThrow()
        val edge = corner.edges.single { edge -> abs(edge.midpoint.x) < NEAR && abs(edge.midpoint.y) < NEAR }
        val filleted = Blends.fillet(corner, listOf(edge), SMALL, "r").orThrow()
        val narrow = Booleans.subtract(filleted, wedge(SMALL, SMALL + NARROW, LEAN)).orThrow()
        return Booleans.subtract(narrow, wedge(SMALL + NARROW, WIDE + 1.0, 2 * LEAN)).orThrow()
    }

    /** What lies under the floor from [from] to [to] along its end, out from a slant of [lean] through the floor's edge. */
    private fun wedge(from: Double, to: Double, lean: Double): Body {
        val start = Vec2(0.0, 0.0)
        val deep = 2 * WALL
        val outline = listOf(Vec2(-deep, lean * deep), Vec2(-deep, 0.0), start).map(Segment::LineTo)
        val profile = Profile(ProfileLoop.Path(start, outline))
        return Solids.extrude(profile, Frame(Vec3(from, 0.0, 0.0), Vec3.Y, Vec3.Z), to - from, "u$from").orThrow()
    }

    private companion object {
        const val SMALL = 2.0
        const val LARGE = 3.0
        const val WIDE = 10.0
        const val WALL = 5.0
        const val LONG = 20.0
        const val NARROW = 0.2
        const val LEAN = 0.25
        const val NEAR = 1e-6
    }
}
