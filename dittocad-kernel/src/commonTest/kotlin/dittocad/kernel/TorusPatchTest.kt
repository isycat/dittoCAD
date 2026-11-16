package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A slanted block whose upright edges are rounded and whose top's edges are rounded smaller, each corner where they
 * meet a torus written as a B-spline, as a file gives such a patch: its corners on the top meet the top, a round and
 * the patch alone, with one line the faces there touch along or none, as Plaque de base's do. A move that makes the
 * patches anew places those corners from the faces already made, never from the patch itself, whose making asked for
 * them (a move of Plaque de base's face48, face96 or face97 ran out of stack so).
 */
class TorusPatchTest {
    private val rounded: Body = rounded(FOOT, HEIGHT)

    /** [rounded] with each torus written as a B-spline. */
    private val filed: Body = Body(
        rounded.faces.map { face ->
            val torus = face.surface as? Torus ?: return@map face
            val written = torusAsBSpline(torus, face.edges.map { it.midpoint }.reduce(Vec3::plus) / face.edges.size.toDouble())
            val at = face.edges.first().midpoint
            Face(written, (written.normal(written.parameters(at)) dot face.normalAt(at)) > 0.0, face.loops, face.name)
        },
    )

    /**
     * [filed] with each round along the top written as a B-spline too, every other one facing in toward its axis with
     * the face turned to match: the corners and the rounds between them all B-splines, each beside the others, as a
     * file's rounds and corners are.
     */
    private val allFiled: Body = Body(
        filed.faces.map { face ->
            val cylinder = face.surface as? Cylinder ?: return@map face
            if (abs(cylinder.frame.z.z) > 0.5) return@map face
            val along = face.edges.flatMap { listOf(it.start, it.end).map(it.curve::point) }
                .map { (it - cylinder.frame.origin) dot cylinder.frame.z }
            val reach = along.maxOf { it } - along.minOf { it }
            val outward = face.name.value.last(Char::isDigit).digitToInt() % 2 == 1
            val middle = face.edges.map { it.midpoint }.reduce(Vec3::plus) / face.edges.size.toDouble()
            val written = cylinder.written(middle, along.minOf { it } - reach, along.maxOf { it } + reach, outward)
            Face(written, face.forward == outward, face.loops, face.name)
        },
    )

    @Test
    fun roundsAndCornersAllWrittenAsBSplinesAreMadeAnewTogether() {
        assertEquals(8, allFiled.faces.count { it.surface is BSplineSurface }, "the block's rounds along its top and corner patches")
        assertNear(rounded.properties.volume, checkedProperties(allFiled).volume, 1e-9, "the block written as B-splines:")
        movesMatchBlocksMadeAfresh(allFiled)
    }

    @Test
    fun aPatchsCornersAreFoundFromTheFacesMadeBeforeIt() {
        assertEquals(4, filed.faces.count { it.surface is BSplineSurface }, "the block's corner patches")
        movesMatchBlocksMadeAfresh(filed)
    }

    /** Each move of [body]'s sides and top, each way, matched by the block made afresh with that face where it goes. */
    private fun movesMatchBlocksMadeAfresh(body: Body) {
        FOOT.indices.map { side -> FaceName("p.side$side") to side }.plus(FaceName("p.top") to null).forEach { (face, side) ->
            listOf(0.5, -0.5, 0.005).forEach { distance ->
                val moved = Shells.moveFace(body, face, distance).orThrow()
                // The block made afresh with that face where the move puts it, rounded the same.
                val made = side?.let { rounded(moved(FOOT, it, distance), HEIGHT) } ?: rounded(FOOT, HEIGHT + distance)
                assertNear(made.properties.volume, checkedProperties(moved).volume, 1e-9, "${face.value} moved $distance:")
            }
        }
    }

    /** The block on [foot] [height] tall, its upright edges rounded and then its top's. */
    private fun rounded(foot: List<Vec2>, height: Double): Body {
        val block = Solids.extrude(Profile.polygon(foot), Frame.WORLD, height, "p").orThrow()
        val (top, bottom) = listOf("p.top", "p.bottom").map { name -> block.faces.single { it.name == FaceName(name) } }
        val upright = Blends.fillet(block, block.edges.filter { it !in top.edges && it !in bottom.edges }, 3.0, "u").orThrow()
        return Blends.fillet(upright, upright.faces.single { it.name == top.name }.edges, 2.0, "f").orThrow()
    }

    /** [foot] with its side [side], from its corner of that index to the next, moved out by [distance]. */
    private fun moved(foot: List<Vec2>, side: Int, distance: Double): List<Vec2> {
        val line = { k: Int -> foot[k % foot.size] to foot[(k + 1) % foot.size] }
        val (a, b) = line(side)
        val out = (b - a).let { Vec2(it.y, -it.x) * (distance / it.length) }
        val (start, end) = meeting(line(side + foot.size - 1), a + out to b + out) to meeting(a + out to b + out, line(side + 1))
        return foot.indices.map { k ->
            when (k) {
                side -> start
                (side + 1) % foot.size -> end
                else -> foot[k]
            }
        }
    }

    /** Where the lines through [one]'s points and through [other]'s meet. */
    private fun meeting(one: Pair<Vec2, Vec2>, other: Pair<Vec2, Vec2>): Vec2 {
        val (p, r) = one.first to one.second - one.first
        val (q, s) = other.first to other.second - other.first
        val along = ((q - p).x * s.y - (q - p).y * s.x) / (r.x * s.y - r.y * s.x)
        return p + r * along
    }
}

/** The slanted block's foot, its corners in order round it. */
private val FOOT = listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(50.0, 30.0), Vec2(10.0, 30.0))

/** The block's height. */
private const val HEIGHT = 20.0

/** [torus] as a rational B-spline of degree 2 each way, its seams away from [middle]: round the axis, and inside the tube. */
internal fun torusAsBSpline(torus: Torus, middle: Vec3): BSplineSurface {
    val z = torus.frame.z
    val x = (torus.frame.origin - middle).let { it - z * (it dot z) }.normalized()
    val y = z cross x
    val half = sqrt(0.5)
    val round = listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
    val tube = round.map { (a, b) -> -a to -b }
    val weights = List(round.size) { if (it % 2 == 0) 1.0 else half }
    val knots = listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.5, 0.5, 0.75, 0.75, 1.0, 1.0, 1.0)
    val net = round.map { (a, b) ->
        tube.map { (out, up) -> torus.frame.origin + (x * a + y * b) * (torus.major + torus.minor * out) + z * (torus.minor * up) }
    }
    return BSplineSurface(2, 2, knots, knots, net, weights.map { a -> weights.map { b -> a * b } })
}
