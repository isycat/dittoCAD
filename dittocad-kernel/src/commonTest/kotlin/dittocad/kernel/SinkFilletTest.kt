package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A plate's top face with five countersunk holes in it, each rim rounded into its cone (report 379): the fillets are
 * found, the face moves with them, and they come off and go back, though a fillet cannot be carried along a cone.
 */
class SinkFilletTest {
    private val top = FaceName("plate.top")

    /** A countersink's cutter at ([x], 20): a cone from radius 6 at the plate's top down to a bore of radius 3. */
    private fun sink(x: Double, index: Int): Body {
        val path = listOf(Vec2(6.0, 11.0), Vec2(6.0, 10.0), Vec2(3.0, 7.0), Vec2(3.0, -1.0), Vec2(0.0, -1.0), Vec2(0.0, 11.0))
        val profile = Profile(ProfileLoop.Path(Vec2(0.0, 11.0), path.map(Segment::LineTo)))
        val upright = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(profile, Frame(Vec3(x, 20.0, 0.0), Vec3.X, Vec3.Z), upright, 2 * PI, "sink$index").orThrow()
    }

    /** The 100 by 40 by 10 plate with its five countersunk holes. */
    private fun sunk(): Body =
        (0 until 5).fold(box(100.0, 40.0, 10.0, name = "plate")) { body, i -> Booleans.subtract(body, sink(10.0 + 20.0 * i, i)).orThrow() }

    /** [sunk] with each hole's rim on the top rounded at [radius]. */
    private fun rimmed(radius: Double = 1.0): Body {
        val plate = sunk()
        val rims = plate.faces.single { it.name == top }.edges.filter { it.isClosed }
        return Blends.fillet(plate, rims, radius, "round").orThrow()
    }

    private fun Body.volume() = checkedProperties(this).volume

    @Test
    fun aRimFilletRunningIntoACountersinkIsFound() {
        val body = rimmed()
        val rounds = Rounds.of(body)
        assertEquals(5, rounds.size, "one round a rim")
        rounds.forEach { round ->
            assertNear(1.0, round.radius)
            val beside = (round.sides.first + round.sides.second).map { name -> body.faces.single { it.name == name }.surface }
            assertTrue(beside.any { it is Plane } && beside.any { it is Cone }, "between the top and a cone")
        }
    }

    @Test
    fun rimFilletsOnCountersinksComeOffAndGoBackAtAnotherRadius() {
        val body = rimmed()
        val rounds = Rounds.of(body).map { it.face }.toSet()
        assertNear(sunk().volume(), Rounds.remove(body, rounds).orThrow().volume(), 1e-9, "the plate as sunk")
        val smaller = rounds.fold(body) { made, round -> Rounds.resize(made, setOf(round), 0.5).orThrow() }
        assertNear(rimmed(0.5).volume(), smaller.volume(), 1e-9, "rounded at half a millimetre")
        assertEquals(body.faces.map { it.name }.toSet(), smaller.faces.map { it.name }.toSet(), "every face named as it was")
    }

    /** The top moved takes its rim fillets off, moves, and rounds the rims again where the cones now meet it. */
    @Test
    fun theTopFaceMovesWithItsRimFilletsRoundedAnew() {
        val body = rimmed()
        listOf(0.5, -0.5, 2.0).forEach { distance ->
            val moved = Shells.moveFace(body, top, distance).orThrow()
            val rounds = Rounds.of(moved)
            assertEquals(5, rounds.size, "the five fillets, moved $distance")
            assertTrue(rounds.all { abs(it.radius - 1.0) < 1e-9 }, "each at its radius, moved $distance")
            assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "every face named as it was")
            assertNear(body.volume(), Shells.moveFace(moved, top, -distance).orThrow().volume(), 1e-9, "and back from $distance")
        }
    }
}
