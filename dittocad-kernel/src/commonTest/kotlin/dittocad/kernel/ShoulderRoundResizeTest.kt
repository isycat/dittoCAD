package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A bottle's shoulder: a body widening slowly up to a ridge, then narrowing faster above it, both cones about its axis,
 * the ridge rounded. Each cone ends at its own widest on the round, along the round's rail: they are the faces it rounds.
 * Taking the round off to put it back at another radius took the cones off with it, as a chamfer's turn about a rounded
 * upright closes when the upright's fillet does, and the faces it rounded no longer met.
 */
class ShoulderRoundResizeTest {
    /** The shoulder with its ridge rounded at [radius]. */
    private fun shoulder(radius: Double): Body {
        val profile = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(27.0, 0.0), Vec2(30.0, 5.0), Vec2(31.0, 15.0), Vec2(28.6, 25.0), Vec2(18.0, 30.0), Vec2(0.0, 30.0)),
        )
        val turned = Solids.revolve(profile, Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), TWO_PI, "bottle").orThrow()
        val ridge = { edge: Edge -> edge.midpoint.let { kotlin.math.abs(it.y - 15.0) < 1e-6 } }
        return Blends.fillet(turned, turned.edges.filter(ridge), radius, "shoulder").orThrow()
    }

    @Test
    fun theShouldersRoundGoesBackAtAnotherRadiusBetweenItsCones() {
        val body = shoulder(20.0)
        val round = Rounds.of(body).single()
        val resized = Rounds.resize(body, setOf(round.face), 22.0).orThrow()
        assertNear(MassProperties.of(shoulder(22.0)).volume, checkedProperties(resized).volume, 1e-6)
        val sides = (round.sides.first + round.sides.second).toSet()
        assertEquals(sides, resized.faces.filter { it.name in sides && it.surface is Cone }.map { it.name }.toSet(), "both cones stay")
        assertEquals(body.faces.map { it.name }.toSet(), resized.faces.map { it.name }.toSet(), "every face named as it was")
    }
}
