package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A sector of a thick ring about x, its curved outer wall rounded small along both its edges with the flat sides (a
 * wall of the reference RC buggy file). The wall runs smoothly into a fillet along each edge, as a fillet runs into its
 * sides, but it is the wall between them: moved, it moves as a face and the fillets follow it, and it is not resized
 * as a fillet of its own radius between the two.
 */
class WallBetweenRoundsMoveTest {
    @Test
    fun theWallBetweenTwoRoundsIsNoFillet() {
        val body = rounded(WALL)
        val wall = wallOf(body)
        assertNull(Rounds.roundOf(body, wall.name), "the wall read as a fillet")
        assertEquals(2, Rounds.of(body).size, "the fillets: the two rounds alone")
    }

    @Test
    fun theWallMovedIsTheBodyMadeWithTheWallThere() {
        val body = rounded(WALL)
        val wall = wallOf(body).name
        listOf(0.2, -0.2).forEach { distance ->
            val moved = Shells.moveFace(body, wall, distance).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "the wall moved $distance: the check")
            assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "the wall moved $distance: its faces")
            val afresh = rounded(WALL + distance).properties.volume
            assertNear(afresh, moved.properties.volume, 1e-9, "the wall moved $distance, beside one made so:")
        }
    }

    private fun wallOf(body: Body) = body.faces.single {
        (it.surface as? Cylinder)?.radius?.let { radius -> abs(radius - WALL) < 1e-9 } ==
            true
    }

    /** The sector, its outer wall at [wall], the wall's two edges with the flat sides rounded [ROUND]. */
    private fun rounded(wall: Double): Body {
        val at = { radius: Double, angle: Double -> Vec2(radius * cos(angle), radius * sin(angle)) }
        val path = ProfileLoop.Path(
            at(INNER, FROM),
            listOf(
                Segment.LineTo(at(wall, FROM)),
                Segment.ArcTo(at(wall, TO), Vec2(0.0, 0.0), true),
                Segment.LineTo(at(INNER, TO)),
                Segment.ArcTo(at(INNER, FROM), Vec2(0.0, 0.0), false),
            ),
        )
        val body = Solids.extrude(Profile(path), Frame(Vec3(0.0, 0.0, 0.0), Vec3.Y, Vec3.Z), LONG, "a").orThrow()
        val edges = body.edges.filter { edge ->
            edge.curve is Line && listOf(edge.startVertex, edge.endVertex).all { abs(hypot(it.position.y, it.position.z) - wall) < 1e-9 }
        }
        assertEquals(2, edges.size, "the wall's edges with the sides")
        return Blends.fillet(body, edges, ROUND, "round").orThrow()
    }

    private companion object {
        const val WALL = 34.5
        const val INNER = 26.5
        const val LONG = 20.0
        const val ROUND = 2.0
        const val FROM = -60.0 * PI / 180
        const val TO = -45.0 * PI / 180
    }
}
