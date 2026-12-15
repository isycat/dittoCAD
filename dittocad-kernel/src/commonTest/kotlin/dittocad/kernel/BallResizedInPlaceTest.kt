package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Rounds resized where they lie with what they meet: a box corner whose three edges are rounded, three rounds and the
 * ball where they meet, and a boss's foot round, a ring closed on itself. Resized alone, each is made anew where it lies
 * at the new radius, the ball with its rounds whether it is named with them or not, and the part comes out as it is
 * built at that radius from scratch.
 */
class BallResizedInPlaceTest {
    /** A box whose corner at the origin has its three edges rounded at [radius]. */
    private fun corner(radius: Double): Body {
        val block = box(SIDE, SIDE, SIDE, name = "block")
        val edges = block.edges.filter { edge ->
            listOf(edge.startVertex.position, edge.endVertex.position).any { it.length < 1e-9 }
        }
        return Blends.fillet(block, edges, radius, "corner").orThrow()
    }

    /** A plate with a round boss standing on it, the boss's foot rounded at [radius]. */
    private fun boss(radius: Double): Body {
        val plate = box(SIDE, SIDE, 2.0, Vec3(-SIDE / 2, -SIDE / 2, -2.0), "plate")
        val joined = Booleans.union(plate, cylinder(3.0, 4.0, Frame.WORLD, "boss")).orThrow()
        val foot = joined.edges.filter { edge -> abs(edge.midpoint.z) < 1e-9 && edge.midpoint.length < 4.0 }
        return Blends.fillet(joined, foot, radius, "foot").orThrow()
    }

    private fun named(body: Body, prefix: String, ball: Boolean): Set<FaceName> =
        body.faces.filter { it.name.value.startsWith(prefix) && (ball || it.surface !is Sphere) }.mapTo(LinkedHashSet()) { it.name }

    private fun assertBuiltAt(fresh: Body, resized: Body, what: String) {
        assertNear(checkedProperties(fresh).volume, checkedProperties(resized).volume, 1e-12, what)
        assertEquals(fresh.faces.map { it.name }.toSet(), resized.faces.map { it.name }.toSet(), "every face named as built, $what")
    }

    @Test
    fun theBallIsMadeAnewAtTheNewRadiusWithItsRounds() {
        val body = corner(RADIUS)
        listOf(true, false).forEach { ball ->
            val asked = named(body, "corner", ball)
            val inPlace = RoundWork.inPlace
            val resized = Rounds.resize(body, asked, SMALLER, alone = true).orThrow()
            assertEquals(1L, RoundWork.inPlace - inPlace, "resized in place, ball named: $ball")
            assertBuiltAt(corner(SMALLER), resized, "ball named: $ball")
            val sphere = resized.faces.single { it.surface is Sphere }.surface as Sphere
            assertNear(SMALLER, sphere.radius, 1e-12, "the ball's radius, ball named: $ball")
        }
    }

    @Test
    fun aRingRoundClosedOnItselfIsMadeAnewWhereItLies() {
        val body = boss(RADIUS)
        assertEquals(1, body.faces.count { it.surface is Torus }, "the foot is one ring")
        val inPlace = RoundWork.inPlace
        val resized = Rounds.resize(body, named(body, "foot", ball = false), SMALLER, alone = true).orThrow()
        assertEquals(1L, RoundWork.inPlace - inPlace, "resized in place")
        assertBuiltAt(boss(SMALLER), resized, "the foot ring")
    }

    private companion object {
        const val SIDE = 20.0
        const val RADIUS = 1.0
        const val SMALLER = 0.6
    }
}
