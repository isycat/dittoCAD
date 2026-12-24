package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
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
private const val UPRIGHT = 1.0 - 1e-9
private const val WAVER = 5e-6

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

    private fun cornered(filed: (Body) -> Body = { it }): Body =
        eased(filed) { body, corner -> Blends.fillet(body, corner, CORNER_ROUND, "u").orThrow() }

    /** The block with its kink rounded, as [filed], and one corner eased by [ease], from the floor to the top. */
    private fun eased(filed: (Body) -> Body = { it }, ease: (Body, List<Edge>) -> Body): Body {
        val block = Booleans.intersect(side(Frame(Vec3(0.0, WIDE, 0.0), Vec3.X, Vec3.Z), "a"), side(Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), "b"))
            .orThrow()
        val kinks = block.edges.filter { edge ->
            listOf(edge.startVertex, edge.endVertex).all { abs(it.position.z - KINK) < 1e-9 }
        }
        assertEquals(4, kinks.size, "the kink runs round")
        val kinked = filed(Blends.fillet(block, kinks, KINK_ROUND, "k").orThrow())
        // The block is square: the edge up its corner and the seam between the rounds there lie on its diagonal.
        val corner = kinked.edges.filter { edge -> edge.midpoint.let { abs(it.x - it.y) < 1e-9 && it.x > WIDE / 2 } }
        assertEquals(3, corner.size, "upright, over the kink's round and on up the leaning walls")
        val rounded = ease(kinked, corner)
        val (before, after) = kinked.volumeAsFiled() to rounded.volumeAsFiled()
        assertTrue(after < before, "easing it takes some of the corner: $before to $after")
        return rounded
    }

    @Test
    fun aFilletRollsOnWhereBothItsFacesRunOnIntoRounds() {
        checkedProperties(cornered())
    }

    /**
     * A file fits the corner's edge to where its faces meet, wavering within a hundredth of a micron, so that it leaves
     * the kink a few millionths off the way it came: the faces say it runs on, and the fillet is the one along it exact.
     */
    @Test
    fun aFilletRollsOnAlongAnEdgeWaveringWithinItsFit() {
        val wavering = { body: Body ->
            body.refiled { edge ->
                val curve = edge.curve
                val upright = curve is Line && abs(curve.direction.z) > UPRIGHT
                val pace = 2 * PI / (edge.end - edge.start)
                val along = Vec3(1.0, 1.0, 0.0) * WAVER
                val filed = hermiteThrough(
                    { t -> curve.point(t) + along * sin(pace * (t - edge.start)) },
                    { t -> curve.derivative(t) + along * (pace * cos(pace * (t - edge.start))) },
                    edge.start,
                    edge.end,
                    WAVER * WAVER,
                )
                listOf(if (upright) Edge(filed, edge.start, edge.end, edge.startVertex, edge.endVertex) else edge)
            }
        }
        assertNear(cornered().properties.volume, cornered(wavering).properties.volume, 1e-7, "along the edge as filed:")
    }

    /** A chamfer up the same corner is one band for each pair of faces it lies between, each running on into the next. */
    @Test
    fun aChamferRunsOnWhereBothItsFacesRunOnIntoRounds() {
        val body = eased { body, corner -> Blends.chamfer(body, corner, CORNER_ROUND, "u").orThrow() }
        assertEquals(emptyList(), BodyCheck.findings(body).map { it.said })
        val bands = body.faces.filter { it.name.value.startsWith("u") }
        assertTrue(bands.size >= 3, "a band for the upright, the round and the leaning part: ${bands.map { it.name }}")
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
