package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cone
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A round that tapers along its edge, a cone between two flat faces it runs smoothly into, as a file writes a round
 * growing from a point (Voron MiniSB toolhead, face 433). Moved, it slides along the line the two faces meet on, so it
 * still runs smoothly into both, until its middle lies where the move takes it, as a fillet moved is the fillet whose
 * middle lies there.
 */
class TaperedRoundMoveTest {
    @Test
    fun aTaperedRoundPulledOutSlidesAlongItsEdge() = assertMoves(BY)

    @Test
    fun aTaperedRoundPushedInSlidesAlongItsEdge() = assertMoves(-BY)

    @Test
    fun aTaperedRoundPulledFurtherSlidesAlongItsEdge() = assertMoves(FAR)

    /** The round moved [by]: the body is sound, the round still a cone, and its middle moved [by] along its normal. */
    private fun assertMoves(by: Double) {
        val body = rounded()
        val round = body.faces.single { it.surface is Cone }
        val edges = round.edges.map { it.midpoint }
        val middle = round.surface.let { it.point(it.parameters(edges.reduce { a, b -> a + b } / edges.size.toDouble())) }
        val moved = Shells.moveFace(body, round.name, by).orThrow()
        val findings = BodyCheck.findings(moved)
        assertTrue(findings.isEmpty(), "moved $by, the body is sound: $findings")
        val after = moved.faces.single { it.name == round.name }
        assertTrue(after.surface is Cone, "moved $by, the round is still a cone")
        val there = middle + round.normalAt(middle) * by
        val off = after.surface.signedDistance(there)
        assertTrue(abs(off) <= NEAR, "moved $by, its middle lies $off off where the move takes it")
    }

    /** A box's top front edge rounded with a radius growing from 2 to 5 along it: the round is a cone. */
    private fun rounded(): Body {
        val body = box(40.0, 30.0, 20.0)
        val front = Blends.edgesBetween(body, FaceName("box.top"), FaceName("box.side0"))
        return Blends.filletVarying(body, front, 2.0, 5.0, "f").orThrow()
    }

    private companion object {
        const val BY = 0.05
        const val FAR = 0.5

        /** How near the moved round passes where its middle should be. */
        const val NEAR = 1e-9
    }
}
