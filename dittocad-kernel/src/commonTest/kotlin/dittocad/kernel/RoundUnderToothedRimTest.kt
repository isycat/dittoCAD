package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A wheel whose rim is rounded into its top, with gaps cut between teeth through the rim and into the round, each gap
 * ending within the round's width (the RC buggy's flywheel). The round is one face: a whole circle along the top, and
 * a piece along each tooth's tip. Taken off, the top goes on out to the rim round every gap, since the gaps end on
 * the top and not on the tips; resized, it is taken off so first. It was refused with "a move that closes up a face
 * running smoothly into the faces beside it along 7 edges is not built yet": tips on opposite sides of the wheel were
 * read as facing opposite ways, and the gaps were handed to the tips, where their ends have no place.
 */
class RoundUnderToothedRimTest {
    private fun gap(turn: Double): Body {
        val at = { r: Double, side: Double -> Vec2(r * cos(turn) - side * sin(turn), r * sin(turn) + side * cos(turn)) }
        val outline = listOf(at(GAP_END, 0.0), at(OUTSIDE, -HALF_GAP), at(OUTSIDE, HALF_GAP))
        return Solids.extrude(Profile.polygon(outline), Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), HEIGHT + 2.0, "gap").orThrow()
    }

    private fun toothed(wheel: Body): Body =
        (0 until TEETH).fold(wheel) { body, tooth -> Booleans.subtract(body, gap(2 * PI * tooth / TEETH)).orThrow() }

    private val plain = cylinder(RADIUS, HEIGHT, name = "wheel")

    private fun rounded(radius: Double): Body {
        val rim = plain.edges.filter { it.curve is Circle && abs(it.midpoint.z - HEIGHT) < 1e-9 }
        return Blends.fillet(plain, rim, radius, "rim").orThrow()
    }

    private val wheel = toothed(rounded(ROUND))

    private fun round(body: Body): Set<FaceName> = body.faces.filter { it.surface is Torus }.mapTo(LinkedHashSet()) { it.name }

    @Test
    fun theRoundIsOneFaceWithAPieceOfItsRailAlongEachTip() {
        val face = wheel.faces.single { it.surface is Torus }
        assertEquals(2, face.loops.size, "a circle along the top, and the toothed side")
        assertEquals(TEETH * 3 + 1, face.edges.size, "a rail piece and two gap sides a tooth, and the circle")
    }

    @Test
    fun takenOffTheTopGoesOnToTheRimRoundEveryGap() {
        val bare = Rounds.remove(wheel, round(wheel)).orThrow()
        assertTrue(bare.faces.none { it.surface is Torus }, "the round is gone")
        assertEquals(wheel.faces.size - 1, bare.faces.size, "and nothing else: each tooth keeps its own tip")
        assertNear(checkedProperties(toothed(plain)).volume, checkedProperties(bare).volume, 1e-9, "the toothed wheel never rounded")
    }

    @Test
    fun resizedLargerItIsTheWheelRoundedAtThatRadiusAndThenToothed() {
        val resized = Rounds.resize(wheel, round(wheel), LARGER).orThrow()
        assertNear(checkedProperties(toothed(rounded(LARGER))).volume, checkedProperties(resized).volume, 1e-9, "rounded at $LARGER")
    }

    @Test
    fun resizedNarrowerThanTheGapsReachItIsInAPieceOnEachTooth() {
        val resized = Rounds.resize(wheel, round(wheel), NARROW).orThrow()
        assertEquals(TEETH, resized.faces.count { it.surface is Torus }, "a piece of the round on each tooth")
        assertNear(checkedProperties(toothed(rounded(NARROW))).volume, checkedProperties(resized).volume, 1e-9, "rounded at $NARROW")
    }

    private companion object {
        const val RADIUS = 10.0
        const val HEIGHT = 6.0
        const val TEETH = 6
        const val ROUND = 1.0
        const val LARGER = 1.5
        const val NARROW = 0.4

        /** How far from the axis each gap ends: within the round at [ROUND] and [LARGER], short of it at [NARROW]. */
        const val GAP_END = 9.3
        const val OUTSIDE = 12.0
        const val HALF_GAP = 1.2
    }
}
