package dittocad.kernel

import dittocad.kernel.check.boundedArea
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A ring whose bore flares out as it rises, then turns over in a quarter of a torus and runs back in under its flat top,
 * which leaves the crown of the tube in a knife edge: the top folds back along the tube's own tangent there, as a beer
 * bottle's mouth meets the lip above it. Moved alone, the bore takes the torus with it where the two meet, and the
 * torus's edge with the top, where its bend has faded out, stays as it was: the two only touch there, along no line a
 * search for where they meet could settle on.
 */
class RoundedRimMoveTest {
    @Test
    fun theBoreMovedTakesTheTorusAndLeavesItsEdgeWithTheTop() {
        val body = ring()
        val bore = body.faces.single { it.surface is Cone }
        val torus = body.faces.single { it.surface is Torus }
        val top = body.faces.single { it.surface is Plane && it.edges.any { edge -> edge in torus.edges } }
        listOf(MOVE, -MOVE).forEach { by ->
            val moved = Shells.moveFace(body, bore.name, by).orThrow()
            val volume = checkedProperties(moved).volume - checkedProperties(body).volume
            // The bore goes all the way, the torus part of the way.
            assertTrue(volume * by > 0.0 && abs(volume) >= bore.boundedArea() * abs(by) * SHARE, "moved $by: volume grew by $volume")
            assertEquals(body.faces.size, moved.faces.size, "moved $by: the faces are those there were")
            val topNow = moved.faces.single { it.name == top.name }
            assertEquals(top.surface, topNow.surface, "moved $by: the top stays")
            assertTrue(abs(topNow.boundedArea() - top.boundedArea()) <= 1e-9 * top.boundedArea(), "moved $by: the top keeps its edge")
        }
    }

    /**
     * The ring's profile turned about its axis: its floor, its outer wall, its flat top in to the torus's crown, the
     * torus back out and down to where it meets the bore, and the bore, flaring out by [LEAN] as it rises, down to the floor.
     */
    private fun ring(): Body {
        val centre = Vec2(CROWN, HEIGHT - ROUND)
        // The torus meets the bore where its radius lies square to the bore, out and down from its centre.
        val meets = centre + Vec2(1.0, -LEAN) * (ROUND / sqrt(1.0 + LEAN * LEAN))
        val foot = Vec2(meets.x - LEAN * meets.y, 0.0)
        val outline = listOf(
            Segment.LineTo(Vec2(RADIUS, 0.0)),
            Segment.LineTo(Vec2(RADIUS, HEIGHT)),
            Segment.LineTo(Vec2(CROWN, HEIGHT)),
            Segment.ArcTo(meets, centre, counterclockwise = false),
            Segment.LineTo(foot),
        )
        return Solids.revolve(Profile(ProfileLoop.Path(foot, outline)), Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "ring")
            .orThrow()
    }

    private companion object {
        const val RADIUS = 20.0
        const val HEIGHT = 15.0
        const val ROUND = 2.0
        const val CROWN = 11.0
        const val LEAN = 0.45
        const val MOVE = 0.05

        /** How much of the wall's own share of the volume a move at least makes: the torus only adds to it. */
        const val SHARE = 0.99
    }
}
