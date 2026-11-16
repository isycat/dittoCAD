package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val WIDE = 40.0
private const val HIGH = 20.0
private const val DEEP = 10.0
private const val PIECES = 8
private const val PARTED = "which lies on the same surface, at a corner alone"
private const val UNMET = "the offsets of the faces round a corner do not meet at one point"

/**
 * Two V grooves of one depth crossing in a block's top, as a screw's cross recess: where their roots cross, each of the
 * four flanks lies in two pieces that meet at that point alone. Nothing between the two is there to see: whoever picks
 * one half picks the flank, and the whole flank moves. Where the roots cross, the corner of eight faces then needs
 * solving anew, which is not built yet: the move is refused there, at that corner, and no half is left behind.
 */
class CrossRecessTest {
    private fun groove(frame: Frame, name: String): Body {
        val over = HIGH + 2.0
        val reach = over - (HIGH - DEEP)
        val path = listOf(
            Segment.LineTo(Vec2(WIDE / 2 + reach, over)),
            Segment.LineTo(Vec2(WIDE / 2 - reach, over)),
            Segment.LineTo(Vec2(WIDE / 2, HIGH - DEEP)),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(Vec2(WIDE / 2, HIGH - DEEP), path)), frame, WIDE + 10.0, name).orThrow()
    }

    private fun recessed(): Body {
        val along = groove(Frame(Vec3(-5.0, 0.0, 0.0), Vec3.Y, Vec3.Z), "along")
        val across = groove(Frame(Vec3(0.0, WIDE + 5.0, 0.0), Vec3.X, Vec3.Z), "across")
        return Booleans.subtract(Booleans.subtract(box(WIDE, WIDE, HIGH), along).orThrow(), across).orThrow()
    }

    private val centre = Vec3(WIDE / 2, WIDE / 2, HIGH - DEEP)

    private fun Body.flanks() = faces.filter { face ->
        face.edges.any { edge ->
            listOf(edge.startVertex, edge.endVertex).any {
                it.position.distanceTo(centre) <
                    1e-9
            }
        }
    }

    @Test
    fun eachFlankLiesInTwoPiecesThatMeetWhereTheRootsCross() {
        val body = recessed()
        checkedProperties(body)
        assertEquals(PIECES, body.flanks().size)
    }

    @Test
    fun oneHalfOfAFlankMovedMovesTheWholeFlankAndStopsWhereTheRootsCross() {
        val body = recessed()
        body.flanks().forEach { flank ->
            listOf(0.5, -0.5).forEach { by ->
                val moved = outcomeOf { FaceMoves.moved(body, flank.name, by, Tolerance.DEFAULT) { true } }
                assertTrue(moved is Outcome.Failed, "${flank.name} moved $by: $moved")
                assertFalse(PARTED in moved.failure.message, "${flank.name} moved $by leaves no half behind: ${moved.failure.message}")
                assertTrue(
                    UNMET in moved.failure.message && moved.failure.at.any {
                        it.distanceTo(centre) < 1e-9
                    },
                    "${flank.name} moved $by: ${moved.failure}",
                )
            }
        }
    }
}
