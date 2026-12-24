package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A hole through a wall no thicker than the fillet round its mouth, out of which the fillet runs on the wall's far side.
 * The mouth's top touches the underside of a flange the wall flares out into, where it narrows to nothing.
 */
class FilletRoundAHoleThroughAThinWallTest {
    @Test
    fun theFilletRunsOutOnTheFarSideOfTheWall() {
        val body = walled()
        val mouth = body.edges.filter { edge ->
            body.facesOn(edge).any { (it.surface as? Cylinder)?.radius == HOLE } && edge.midpoint.x > (IN + OUT) / 2
        }
        val filleted = Blends.filletMade(body, mouth, RADIUS, "f").orThrow()
        val rounds = filleted.faces.filter { it.surface is Pipe }
        assertEquals(mouth.size, rounds.size)
        val inside = rounds.flatMap { it.edges }.filter { edge -> filleted.facesOn(edge).any { (it.surface as? Cylinder)?.radius == IN } }
        assertEquals(mouth.size, inside.size, "each fillet runs out on the wall's far side")
        assertTrue(checkedProperties(filleted).volume < checkedProperties(body).volume)
    }

    private fun walled(): Body {
        val outline = listOf(
            Segment.LineTo(Vec2(OUT, 0.0)),
            Segment.LineTo(Vec2(OUT, UNDER - FLARE)),
            Segment.ArcTo(Vec2(OUT + FLARE, UNDER), Vec2(OUT + FLARE, UNDER - FLARE), counterclockwise = false),
            Segment.LineTo(Vec2(WIDE, UNDER)),
            Segment.LineTo(Vec2(WIDE, TOP)),
            Segment.LineTo(Vec2(IN, TOP)),
            Segment.LineTo(Vec2(IN, 0.0)),
        )
        val profile = Profile(ProfileLoop.Path(Vec2(IN, 0.0), outline))
        val ring = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "w").orThrow()
        val hole = Solids.cylinder(HOLE, WIDE + 1.0, "h", Frame(Vec3(0.0, 0.0, UNDER - HOLE), Vec3.Y, Vec3.Z)).orThrow()
        return Booleans.subtract(ring, hole).orThrow()
    }

    private companion object {
        const val IN = 3.5
        const val OUT = 4.0
        const val FLARE = 0.4
        const val UNDER = 3.8
        const val TOP = 6.0
        const val WIDE = 8.0
        const val HOLE = 0.25
        const val RADIUS = 0.5
    }
}
