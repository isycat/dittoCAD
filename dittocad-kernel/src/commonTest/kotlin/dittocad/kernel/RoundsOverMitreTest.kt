package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals

private const val UNDER = 3.0

private const val OVER = 1.0

/**
 * Rounds laid over the mitre where two rounds meet: a block's two top edges at a corner rounded alike, meeting in a
 * mitre, and then its upright edge there rounded smaller, running on up over the mitre, as a cup's corner round runs
 * on over the rounds of its rim's bend (cut bench cup "solid 15", faces 92, 93, 94, 105). With the rounds beside a side
 * taken off and put back, both rounds under come off and go back, as one: once the round over their mitre is off, they
 * meet in it again, and one put back alone would have no mitre for the round over it to round. A delete of a round
 * under takes it off from under the round over it once, however many ways of deleting it ask for that.
 */
class RoundsOverMitreTest {
    private val rounded: Body = run {
        val block = box(30.0, 20.0, 10.0)
        val corner = block.vertices.maxBy { it.position.x + it.position.y + it.position.z }
        val top = block.faces.single { it.name == FaceName("box.top") }
        val alongTop = block.edges.filter { (it.startVertex === corner || it.endVertex === corner) && it in top.edges }
        val mitred = Blends.fillet(block, alongTop, UNDER, "u").orThrow()
        val rounds = mitred.faces.filter { it.surface is Cylinder }
        val mitre = mitred.edges.single { edge -> rounds.all { edge in it.edges } }
        val upright = mitred.edges.single { edge ->
            mitred.faces.filter { edge in it.edges }.map { it.name.value }.toSet() == setOf("box.side1", "box.side2")
        }
        Blends.fillet(mitred, listOf(upright, mitre), OVER, "o").orThrow()
    }

    @Test
    fun theRoundsUnderAMitreRoundGoBackTogether() {
        val side = rounded.faces.single { face -> face.name.value == "box.side1" }.name
        val back = Rounds.around(rounded, setOf(side)) { Outcome.Done(it) }.orThrow()
        assertEquals(rounded.faces.map { it.name }.toSet(), back.faces.map { it.name }.toSet(), "the faces, back as they were")
        assertNear(checkedProperties(rounded).volume, checkedProperties(back).volume, 1e-9, "the volume, back as it was")
    }

    @Test
    fun aRoundUnderAnotherIsTakenOffFromUnderItOnceADelete() {
        val under = rounded.faces.first { face -> (face.surface as? Cylinder)?.radius == UNDER }.name
        val before = RoundWork.fromUnder
        Heals.deleteFaces(rounded, setOf(under)).orThrow()
        assertEquals(1L, RoundWork.fromUnder - before, "taken off from under the round over it once")
    }
}
