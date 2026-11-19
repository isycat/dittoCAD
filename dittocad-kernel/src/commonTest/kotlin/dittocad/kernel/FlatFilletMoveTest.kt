package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A fillet along a ridge that is nearly flat, its two faces turned only 10° from each other: its middle lies a fiftieth
 * of a millimetre from the sharp ridge, so pulled out further than that it has no radius left, and the move says how
 * far it goes. Pushed in, it grows, and a push of half a millimetre is still made.
 */
class FlatFilletMoveTest {
    private val turn = 5.0 * PI / 180.0

    /** A block 40 wide whose top rises to a ridge along its middle, each half of the top 5° off level, the ridge rounded. */
    private fun ridge(): Body {
        val rise = 20.0 * tan(turn)
        val outline = listOf(Vec2(40.0, 0.0), Vec2(40.0, 10.0), Vec2(20.0, 10.0 + rise), Vec2(0.0, 10.0), Vec2(0.0, 0.0))
        val profile = Profile(ProfileLoop.Path(Vec2(0.0, 0.0), outline.map(Segment::LineTo)))
        val block = Solids.extrude(profile, Frame.WORLD, 10.0, "b").orThrow()
        val top = block.edges.single { it.startVertex.position.x == 20.0 && it.endVertex.position.x == 20.0 }
        return Blends.fillet(block, listOf(top), RADIUS, "round").orThrow()
    }

    @Test
    fun aNearlyFlatFilletPulledPastItsRidgeSaysHowFarItGoes() {
        val body = ridge()
        val round = Rounds.of(body).single()
        val closes = RADIUS * (1.0 / cos(turn) - 1.0)
        assertNear(closes, round.closesAt, 1e-9, "its middle's way from the ridge")
        val past = assertIs<Outcome.Failed>(Shells.moveFace(body, round.face, 2.0 * closes)).failure
        assertTrue(past.kind == FailureKind.INVALID_INPUT && "closes to a sharp edge" in past.message, past.message)
        val near = Shells.moveFace(body, round.face, closes / 2.0).orThrow()
        assertNear(RADIUS / 2.0, Rounds.of(near).single().radius, 1e-6, "half the way, half the radius")
    }

    @Test
    fun aNearlyFlatFilletPushedInGrows() {
        val body = ridge()
        val round = Rounds.of(body).single()
        val grown = Shells.moveFace(body, round.face, -0.5).orThrow()
        assertEquals(1, Rounds.of(grown).size, "still one fillet")
        assertNear(round.radiusMovedBy(-0.5), Rounds.of(grown).single().radius, 1e-6, "at the radius whose middle lies there")
    }

    private companion object {
        const val RADIUS = 5.0
    }
}
