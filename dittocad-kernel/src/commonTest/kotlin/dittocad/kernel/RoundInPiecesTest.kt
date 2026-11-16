package dittocad.kernel

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.acos
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A block whose upright edge between an upright wall and a slanted one is rounded by a round in two pieces, as a file
 * may give one: a move of either wall makes both pieces anew, parting along the line half way round where they parted.
 */
class RoundInPiecesTest {
    @Test
    fun aRoundInTwoPiecesIsMadeAnewInTwoPieces() {
        val block = block(FOOT)
        assertEquals(2, block.faces.count { it.surface is Cylinder }, "the round's two pieces")
        movesMatchBlocksMadeAfresh(block)
    }

    @Test
    fun aRoundInTwoPiecesWrittenAsBSplinesIsMadeAnew() {
        val block = Body(
            block(FOOT).faces.map { face ->
                val cylinder = face.surface as? Cylinder ?: return@map face
                val middle = face.edges.map { it.midpoint }.reduce(Vec3::plus) / face.edges.size.toDouble()
                Face(cylinder.written(middle, -HEIGHT, 2 * HEIGHT, true), face.forward, face.loops, face.name)
            },
        )
        assertEquals(2, block.faces.count { it.surface is BSplineSurface }, "the round's two pieces")
        movesMatchBlocksMadeAfresh(block)
    }

    /** Each move of the walls the round runs between, each way, matched by the block made afresh with that wall where it goes. */
    private fun movesMatchBlocksMadeAfresh(body: Body) {
        assertNear(block(FOOT).properties.volume, checkedProperties(body).volume, 1e-9, "the block as given:")
        WALLS.forEach { (side, face) ->
            listOf(0.5, -0.5, 0.005).forEach { distance ->
                val moved = Shells.moveFace(body, face, distance).orThrow()
                val made = block(footMoved(FOOT, side, distance))
                assertNear(made.properties.volume, checkedProperties(moved).volume, 1e-9, "${face.value} moved $distance:")
            }
        }
    }

    /**
     * The block on [foot] [HEIGHT] tall, its corner [ROUNDED] rounded by two arcs of one circle that part half way
     * round: its faces named from the slanted wall after the round on, so p.side0 is that wall and p.side3 the upright one.
     */
    private fun block(foot: List<Vec2>): Body {
        val corner = foot[ROUNDED]
        val (into, out) = unit(corner - foot[ROUNDED - 1]) to unit(foot[ROUNDED + 1] - corner)
        val back = (into * -1.0).let { it dot out }.coerceIn(-1.0, 1.0)
        val reach = ROUND / tan(acos(back) / 2)
        val (first, last) = corner - into * reach to corner + out * reach
        val centre = first + Vec2(-into.y, into.x) * ROUND
        val half = centre + unit(corner - centre) * ROUND
        val outline = ProfileLoop.Path(
            last,
            listOf(
                Segment.LineTo(foot[3]),
                Segment.LineTo(foot[0]),
                Segment.LineTo(foot[1]),
                Segment.LineTo(first),
                Segment.ArcTo(half, centre, true),
                Segment.ArcTo(last, centre, true),
            ),
        )
        return Solids.extrude(Profile(outline), Frame.WORLD, HEIGHT, "p").orThrow()
    }
}

/** [v] made a unit long. */
private fun unit(v: Vec2): Vec2 = v * (1.0 / v.length)

/** The block's foot, its corners in order round it: the top's wall slants. */
private val FOOT = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 30.0), Vec2(0.0, 40.0))

/** The corner of [FOOT] the round is at. */
private const val ROUNDED = 2

/** The walls the round runs between, each the side of [FOOT] it stands on with the face it is. */
private val WALLS = listOf(1 to FaceName("p.side3"), 2 to FaceName("p.side0"))

private const val HEIGHT = 20.0
private const val ROUND = 5.0
