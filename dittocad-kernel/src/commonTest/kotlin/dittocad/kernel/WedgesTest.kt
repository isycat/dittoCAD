package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Wedges
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A chain of fillets put back by cutting or filling the space between each and its sharp edge, where blending the edge
 * anew is refused: the same solid as the edges blended at that radius, each face under the name it had.
 */
class WedgesTest {
    /** The 60 by 40 by 10 plate with the edges [chosen] rounded at [radius]. */
    private fun rounded(radius: Double, chosen: (Edge) -> Boolean): Body {
        val plate = box(60.0, 40.0, 10.0, name = "plate")
        return Blends.fillet(plate, plate.edges.filter(chosen), radius, "round").orThrow()
    }

    /** A 60 by 40 by 20 block with a 40 by 20 pocket 15 deep, the pocket's floor and upright edges rounded at [radius]. */
    private fun pocketed(radius: Double): Body {
        val pocket = box(40.0, 20.0, 20.0, Vec3(10.0, 10.0, 5.0), "pocket")
        val cut = Booleans.subtract(box(60.0, 40.0, 20.0, name = "block"), pocket).orThrow()
        val inside = cut.edges.filter { edge -> edge.midpoint.let { it.x in 9.9..50.1 && it.y in 9.9..30.1 && it.z < 19.9 } }
        return Blends.fillet(cut, inside, radius, "round").orThrow()
    }

    /** [body]'s one chain taken off and put back at [radius] by its wedges: as [expected], named as [body]. */
    private fun assertPutBack(body: Body, radius: Double, expected: Body) {
        val rounds = Rounds.of(body)
        val chain = rounds.filter { it.face in rounds.first().chain }
        val sharp = Rounds.remove(body, setOf(chain.first().face)).orThrow()
        val made = Wedges.rounded(sharp, body, chain, radius, Tolerance.DEFAULT)
        assertNear(checkedProperties(expected).volume, checkedProperties(made).volume, 1e-9)
        assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "every face named as it was")
        assertEquals(body.faces.size, made.faces.size, "no face in pieces")
    }

    @Test
    fun aStraightFilletGoesBackAtAnotherRadius() {
        val front = { edge: Edge -> edge.midpoint.z > 9.0 && edge.midpoint.y < 1.0 }
        assertPutBack(rounded(2.0, front), 3.0, rounded(3.0, front))
    }

    @Test
    fun filletsMeetingInMitresGoBackAtAnotherRadius() {
        val top = { edge: Edge -> edge.midpoint.z > 9.0 }
        assertPutBack(rounded(2.0, top), 3.0, rounded(3.0, top))
    }

    @Test
    fun aChainWithBallsAtItsCornersGoesBackAtAnotherRadius() = assertPutBack(rounded(2.0) { true }, 3.0, rounded(3.0) { true })

    /** Fillets in a pocket's inside corners add what those round an outside edge take off. */
    @Test
    fun aPocketsInsideFilletsGoBackAtAnotherRadius() = assertPutBack(pocketed(2.0), 3.0, pocketed(3.0))
}
