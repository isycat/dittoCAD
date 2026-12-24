package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * One piece of a run of fillets made smaller alone, beside pieces a file wrote as B-splines that keep their radius: the
 * smaller piece and the two faces it runs between run straight on past each joint and end on the piece beside.
 */
class PartlyResizedRunTest {
    /** A block with its upright edges rounded at [CORNER], standing on a plate, the edge round its foot rounded at [FOOT]. */
    private fun blockOnPlate(): Body {
        val plate = box(30.0, 30.0, 4.0, Vec3(-15.0, -15.0, -4.0), "plate")
        val block = box(2.0 * HALF_LENGTH, 2.0 * HALF_WIDTH, 6.0, Vec3(-HALF_LENGTH, -HALF_WIDTH, 0.0), "block")
        val upright = block.edges.filter { abs(it.startVertex.position.z - it.endVertex.position.z) > 1.0 }
        val rounded = Blends.fillet(block, upright, CORNER, "corner").orThrow()
        val joined = Booleans.union(plate, rounded).orThrow()
        val foot = joined.edges.filter { edge ->
            listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).all { abs(it.z) < ON && abs(it.x) < HALF_LENGTH + ON }
        }
        return Blends.fillet(joined, foot, FOOT, "foot").orThrow()
    }

    /** The straight piece of the foot's fillet along the block's front. */
    private fun front(body: Body): Face = body.faces.single { face ->
        val cylinder = face.surface as? Cylinder ?: return@single false
        abs(cylinder.radius - FOOT) < ON && abs(cylinder.frame.z.x) > 0.5 && cylinder.frame.origin.y < 0.0
    }

    /** The pieces of the foot's fillet round the block's two front corners. */
    private fun frontCorners(body: Body): List<Face> = body.faces.filter { face ->
        (face.surface as? Torus)?.let { it.frame.origin.y < 0.0 } ?: false
    }

    /** [body] with [target], a piece of a torus, written as a bicubic B-spline that fits it as loosely as a file's may. */
    private fun writtenLoosely(body: Body, target: Face): Body {
        val torus = target.surface as Torus
        val samples = target.edges.flatMap { listOf(it.startVertex.position, it.midpoint, it.endVertex.position) }.map(torus::parameters)
        val spanOf = { values: List<Double> ->
            val turned = values.map { values.first() + ((it - values.first() + PI).mod(2.0 * PI) - PI) }
            turned.min() to turned.max()
        }
        val (u0, u1) = spanOf(samples.map { it.x })
        val (v0, v1) = spanOf(samples.map { it.y })
        // A quarter turn as one cubic: its handles are 4/3 tan(turn / 4) of the way along the tangents.
        val (alongU, alongV) = (4.0 / DEGREE) * tan((u1 - u0) / 4.0) to (4.0 / DEGREE) * tan((v1 - v0) / 4.0)
        val acrossAt = { u: Double ->
            val (from, to) = torus.point(Vec2(u, v0)) to torus.point(Vec2(u, v1))
            listOf(from, from + torus.derivatives(Vec2(u, v0)).second * alongV, to - torus.derivatives(Vec2(u, v1)).second * alongV, to)
        }
        val turningAt = { u: Double -> acrossAt(u - STEP).zip(acrossAt(u + STEP)) { a, b -> (b - a) * (1.0 / (2.0 * STEP)) } }
        val net = listOf(
            acrossAt(u0),
            acrossAt(u0).zip(turningAt(u0)) { p, d -> p + d * alongU },
            acrossAt(u1).zip(turningAt(u1)) { p, d -> p - d * alongU },
            acrossAt(u1),
        )
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        val written = Face(BSplineSurface(DEGREE, DEGREE, knots, knots, net), target.forward, target.loops, target.name, target.origins)
        val stray = written.strays.values.maxOrNull() ?: 0.0
        assertTrue(stray > Tolerance.DEFAULT.linear && stray < LOOSEST_FIT, "the piece written as a B-spline lies $stray mm off its edges")
        return Body(body.faces.map { if (it === target) written else it })
    }

    /**
     * The volume a straight fillet between two flat faces at right angles loses, made smaller from [FOOT] to [SMALL]
     * alone, where each end runs on into a piece of radius [FOOT] round a corner of radius [CORNER]: the sliver between
     * the two arcs along the fillet's length, and past each end the same sliver as far as the piece beside reaches over
     * it. At a height z and a distance d from the upright face the piece beside reaches sqrt(a² − (CORNER + d)²) past
     * the joint, a being CORNER and the old arc's distance at that height; that is integrated over d in closed form and
     * over the height by Simpson's rule, in the angle the old arc turns through.
     */
    private fun removed(length: Double): Double {
        val sliver = (1.0 - PI / 4.0) * (FOOT * FOOT - SMALL * SMALL)
        val pastEnd = { turn: Double ->
            val height = FOOT * (1.0 - cos(turn))
            val reach = CORNER + FOOT * (1.0 - sin(turn))
            val under = if (height < SMALL) SMALL - sqrt(height * (2.0 * SMALL - height)) else 0.0
            val from = CORNER + under
            val over = 0.5 * (reach * reach * PI / 2.0 - from * sqrt(reach * reach - from * from) - reach * reach * asin(from / reach))
            over * FOOT * sin(turn)
        }
        val kink = acos(1.0 - SMALL / FOOT)
        return sliver * length + 2.0 * (simpson(0.0, kink, pastEnd) + simpson(kink, PI / 2.0, pastEnd))
    }

    private fun simpson(from: Double, to: Double, of: (Double) -> Double): Double {
        val step = (to - from) / STRIPS
        val inner = (1 until STRIPS).sumOf { (if (it % 2 == 1) 4.0 else 2.0) * of(from + it * step) }
        return (of(from) + inner + of(to)) * step / 3.0
    }

    @Test
    fun aStraightPieceMadeSmallerAloneEndsOnTheSplinePiecesBesideIt() {
        val exact = blockOnPlate()
        val body = frontCorners(exact).fold(exact, ::writtenLoosely)
        assertEquals(2, body.faces.count { it.surface is BSplineSurface }, "the two pieces beside are B-splines")
        assertFrontResizedAlone(body, exact)
    }

    @Test
    fun aStraightPieceMadeSmallerAloneEndsOnTheExactPiecesBesideIt() = blockOnPlate().let { assertFrontResizedAlone(it, it) }

    /** Makes the front piece of [body], [exact] but for how its faces are written, smaller alone and checks the solid left. */
    private fun assertFrontResizedAlone(body: Body, exact: Body) {
        val piece = front(body)
        val inPlace = RoundWork.inPlace
        val resized = Rounds.resize(body, setOf(piece.name), SMALL, alone = true).orThrow()
        assertEquals(1L, RoundWork.inPlace - inPlace, "resized in place")
        assertEquals(emptyList<String>(), BodyCheck.findings(resized).map { it.message }, "the resized solid is sound")
        val made = resized.faces.single { it.name == piece.name }.surface as Cylinder
        assertNear(SMALL, made.radius, ON, "the piece asked has the radius asked")
        // Past each joint the upright face and the plate run on with it: one new edge at each end, and no new face.
        assertEquals(body.faces.size, resized.faces.size, "no face is made or lost")
        assertEquals(body.edges.size + 2, resized.edges.size, "the corner at each joint on the upright face parts in two")
        val length = 2.0 * (HALF_LENGTH - CORNER)
        assertNear(checkedProperties(exact).volume - removed(length), checkedProperties(resized).volume, VOLUME, "the volume left:")
    }

    private companion object {
        const val ON = 1e-6
        const val HALF_LENGTH = 6.0
        const val HALF_WIDTH = 4.0
        const val CORNER = 1.0
        const val FOOT = 0.6
        const val SMALL = 0.3
        const val DEGREE = 3
        const val STEP = 1e-4
        const val STRIPS = 2000
        const val VOLUME = 1e-9
    }
}
