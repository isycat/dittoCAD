package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

private const val WIDE = 40.0
private const val HIGH = 20.0
private const val DEEP = 10.0
private const val PIECES = 8
private const val FACES = 15
private const val NEAR = 1e-9

/**
 * Two V grooves of one depth crossing in a block's top, as a screw's cross recess: where their roots cross, each of the
 * four flanks lies in two pieces that meet at that point alone. Nothing between the two is there to see: whoever picks
 * one half picks the flank, and the whole flank moves. Its groove's root then rises or sinks past the other's: the
 * groove left the deeper runs on whole across it, and the shallower one's flanks lie in two pieces either side of it.
 */
class CrossRecessTest {
    /** A groove's cutter, its first flank (`side0`) moved [by] out of the block into the groove. */
    private fun groove(frame: Frame, name: String, by: Double = 0.0): Body {
        val over = HIGH + 2.0
        val reach = over - (HIGH - DEEP)
        val shift = by / sqrt(2.0)
        val root = Vec2(WIDE / 2 - shift, HIGH - DEEP + shift)
        val path = listOf(
            Segment.LineTo(Vec2(WIDE / 2 + reach - 2 * shift, over)),
            Segment.LineTo(Vec2(WIDE / 2 - reach, over)),
            Segment.LineTo(root),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(root, path)), frame, WIDE + 10.0, name).orThrow()
    }

    private fun recessed(by: Double = 0.0): Body {
        val along = groove(Frame(Vec3(-5.0, 0.0, 0.0), Vec3.Y, Vec3.Z), "along", by)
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
    fun oneHalfOfAFlankMovedMovesTheWholeFlankAndTheRootsCrossAnew() {
        val body = recessed()
        listOf(0.5, -0.5).forEach { by ->
            // Every flank alike, by the recess's symmetry: as the along groove's first flank moved where it is cut so.
            val expected = recessed(by).properties.volume
            body.flanks().forEach { flank ->
                val moved = FaceMoves.moved(body, flank.name, by, Tolerance.DEFAULT) { true }
                val what = "${flank.name.value} moved $by"
                assertEquals(
                    emptyList(),
                    BodyCheck.findingsSince(moved, listOf(body), Tolerance.DEFAULT).map {
                        it.message
                    },
                    "$what: sound",
                )
                assertNear(expected, moved.properties.volume, 1e-12, "$what:")
                assertEquals(FACES, moved.faces.size, "$what: ${moved.faces.map { it.name.value }}")
                val plane = flank.surface as Plane
                val level = by * if (flank.forward) 1.0 else -1.0
                val onIt = moved.faces.filter { face ->
                    val there = face.surface as? Plane ?: return@filter false
                    abs(abs(there.frame.z dot plane.frame.z) - 1.0) <= NEAR && abs(plane.signedDistance(there.frame.origin) - level) <= NEAR
                }
                // Raised, its root lies over the other's and the other groove parts it; sunk, it runs on whole.
                assertEquals(if (by > 0.0) 2 else 1, onIt.size, "$what: the whole flank moved")
            }
        }
    }
}
