package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDE = 20.0
private const val KINK = 6.0
private const val HIGH = 12.0
private const val LEAN = 3.0
private const val KINK_ROUND = 4.0
private const val CORNER_ROUND = 1.0
private const val MOVE = 0.01

/**
 * A fillet whose edge runs on smoothly where the faces either side of it run on smoothly into others: the upright
 * edge of a block whose walls lean in above a kink rounded all round runs on up into the seam where two of those rounds
 * meet, each wall running on into its round there, and on up the leaning walls' edge. One ball rolls on through, the
 * fillets either side ending on its one arc (cut bench cup "solid 15.face43": its upright rounds run up so over the
 * rounds where its walls turn to slope).
 */
class SmoothPassTest {
    /** A side of the block: upright to the kink, leaning in above it. */
    private fun side(frame: Frame, name: String): Body = Solids.extrude(
        Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(WIDE, 0.0), Vec2(WIDE, KINK), Vec2(WIDE - LEAN, HIGH), Vec2(LEAN, HIGH), Vec2(0.0, KINK)),
        ),
        frame,
        WIDE,
        name,
    ).orThrow()

    private fun cornered(): Body {
        val block = Booleans.intersect(side(Frame(Vec3(0.0, WIDE, 0.0), Vec3.X, Vec3.Z), "a"), side(Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), "b"))
            .orThrow()
        val kinks = block.edges.filter { edge ->
            listOf(edge.startVertex, edge.endVertex).all { abs(it.position.z - KINK) < 1e-9 }
        }
        assertEquals(4, kinks.size, "the kink runs round")
        val kinked = Blends.fillet(block, kinks, KINK_ROUND, "k").orThrow()
        // The block is square: the edge up its corner and the seam between the rounds there lie on its diagonal.
        val corner = kinked.edges.filter { edge -> edge.midpoint.let { abs(it.x - it.y) < 1e-9 && it.x > WIDE / 2 } }
        assertEquals(3, corner.size, "upright, over the kink's round and on up the leaning walls")
        val rounded = Blends.fillet(kinked, corner, CORNER_ROUND, "u").orThrow()
        val (before, after) = checkedProperties(kinked).volume to checkedProperties(rounded).volume
        assertTrue(after < before, "the fillet takes some of the corner: $before to $after")
        return rounded
    }

    @Test
    fun aFilletRollsOnWhereBothItsFacesRunOnIntoRounds() {
        cornered()
    }

    /**
     * The round of the kink moved, read from a file that names no blend: the corner's fillet laid over it comes off
     * first and goes back after it, as for one whose names say so (cut bench cup "solid 15.face29").
     */
    @Test
    fun aRoundUnderAFilletAFileLaidOverItMovesAsOneNamedSo() {
        val named = cornered()
        val file = Body(named.faces.mapIndexed { i, face -> Face(face.surface, face.forward, face.loops, FaceName("w$i"), face.origins) })
        val round = named.faces.indexOfFirst { it.name.value.startsWith("k[") }
        val (byNames, asRead) = listOf(named.faces[round].name, FaceName("w$round")).zip(listOf(named, file)).map { (face, body) ->
            checkedProperties(Shells.moveFace(body, face, MOVE).orThrow()).volume
        }
        assertEquals(byNames, asRead, 1e-6, "the round moved as read from a file and as named")
        assertTrue(asRead > checkedProperties(named).volume, "the round moved out leaves more")
    }
}
