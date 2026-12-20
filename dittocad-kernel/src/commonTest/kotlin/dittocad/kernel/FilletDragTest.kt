package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A fillet's face dragged along its normal (the class of regression case 381, for rounds): the fillet made again at the
 * radius that puts its middle where the drag takes it. Each moved body is held against the part made with that radius
 * in the first place. A square corner's fillet of radius r has its middle r(√2 - 1) from the sharp edge, so a drag of
 * d outwards makes the radius d / (√2 - 1) smaller.
 */
class FilletDragTest {
    private val tolerance = Tolerance.DEFAULT

    private fun radiusAt(radius: Double, by: Double) = radius - by / (sqrt(2.0) - 1.0)

    /** A block 40 by 30 by 20 whose top front edge is rounded [radius], then [cuts] made in it. */
    private fun block(radius: Double, cuts: List<Body> = emptyList()): Body {
        val whole = box(40.0, 30.0, 20.0)
        val edge = Blends.edgesBetween(whole, FaceName("box.top"), FaceName("box.side0"))
        return cuts.fold(Blends.fillet(whole, edge, radius, "round").orThrow()) { body, cut -> Booleans.subtract(body, cut).orThrow() }
    }

    /** A post of 17.5 by 40 whose top rim is rounded [radius]. */
    private fun post(radius: Double): Body {
        val whole = cylinder(17.5, 40.0)
        val rim = Blends.edgesBetween(whole, FaceName("cylinder.top"), FaceName("cylinder.side0"))
        return Blends.fillet(whole, rim, radius, "round").orThrow()
    }

    private fun assertSame(native: Body, moved: Body, what: String) {
        assertEquals(emptyList(), BodyCheck.findings(moved, tolerance).map { it.message }, what)
        assertNear(checkedProperties(native).volume, checkedProperties(moved).volume, what = what)
    }

    @Test
    fun aStraightFilletDraggedIsTheBlockMadeWithThatRadius() {
        val body = block(RADIUS)
        val round = body.faces.single { it.surface is Cylinder }.name
        listOf(-0.4, -0.1, 0.1, 0.5, 1.0).forEach { by ->
            val moved = assertIs<Outcome.Done<Body>>(Shells.moveFace(body, round, by), "dragged $by").value
            assertSame(block(radiusAt(RADIUS, by)), moved, "the fillet dragged $by")
            assertEquals(round, moved.faces.single { it.surface is Cylinder }.name, "the fillet keeps its name")
        }
    }

    @Test
    fun aRingFilletDraggedIsThePostMadeWithThatRadius() {
        val body = post(RADIUS)
        val round = body.faces.single { it.surface is Torus }.name
        listOf(-0.4, -0.1, 0.1, 0.5, 1.0).forEach { by ->
            val moved = assertIs<Outcome.Done<Body>>(Shells.moveFace(body, round, by), "dragged $by").value
            assertSame(post(radiusAt(RADIUS, by)), moved, "the rim's fillet dragged $by")
            assertEquals(round, moved.faces.single { it.surface is Torus }.name, "the fillet keeps its name")
        }
    }

    /**
     * The block with a slot across its top front edge, the edge's piece before the slot rounded [before] and the piece
     * after it [after], and a hole bored down through the second piece's fillet.
     */
    private fun crossed(before: Double, after: Double): Body {
        val (top, front) = FaceName("box.top") to FaceName("box.side0")
        val slotted = Booleans.subtract(box(40.0, 30.0, 20.0), box(4.0, 13.0, 7.0, Vec3(10.0, -1.0, 14.0), "slot")).orThrow()
        val first = Blends.fillet(
            slotted,
            Blends.edgesBetween(slotted, top, front).filter {
                it.midpoint.x < 12.0
            },
            before,
            "round",
        ).orThrow()
        val second = Blends.fillet(first, Blends.edgesBetween(first, top, front).filter { it.midpoint.x > 12.0 }, after, "round").orThrow()
        return Booleans.subtract(second, cylinder(1.0, 24.0, Frame(Vec3(26.0, 1.2, -2.0), Vec3.X, Vec3.Y), "hole")).orThrow()
    }

    /**
     * The volume of [crossed] with both pieces rounded [r], by formula: the block less the slot's 4 by 12 by 6 inside it,
     * less the fillet's section r²(1 − π/4) along the 36 mm of edge either side of the slot, less the hole: its whole
     * disc below the fillet, and above, at each height, the part of the disc behind the fillet's face.
     */
    private fun crossedVolume(r: Double): Double {
        val fillet = r * r * (1 - PI / 4) * 36.0
        // The fillet's face at height z lies g(z) in from the front; the hole's disc of radius 1 is centred 1.2 in.
        val behind = { z: Double ->
            val above = z - (20.0 - r)
            val d = (r - sqrt(maxOf(r * r - above * above, 0.0))) - 1.2
            if (d <= -1.0) {
                PI
            } else if (d >= 1.0) {
                0.0
            } else {
                acos(d) - d * sqrt(1 - d * d)
            }
        }
        val hole = PI * (20.0 - r) + simpson(20.0 - r, 20.0, behind)
        return 40.0 * 30.0 * 20.0 - 4.0 * 12.0 * 6.0 - fillet - hole
    }

    private fun simpson(from: Double, to: Double, f: (Double) -> Double): Double {
        val steps = 4000
        val h = (to - from) / steps
        return (0..steps).sumOf { i ->
            f(from + h * i) * if (i == 0 || i == steps) {
                1.0
            } else if (i % 2 == 1) {
                4.0
            } else {
                2.0
            }
        } * h / 3
    }

    /**
     * A fillet a slot parts in two, with a hole through one piece, dragged by either piece: both pieces are one fillet,
     * on one surface between the same two faces, and are made again together at the new radius, the hole and the slot
     * cut through them as before. Each is the block with the whole edge rounded that much, by formula.
     */
    @Test
    fun aFilletPartedByASlotIsMadeAgainWholeWhicheverPieceIsDragged() {
        val body = crossed(RADIUS, RADIUS)
        assertNear(crossedVolume(RADIUS), checkedProperties(body).volume, relative = 1e-8, what = "the part as made")
        val pieces = body.faces.filter { it.surface is Cylinder && it.name.value.startsWith("round") }
        assertEquals(2, pieces.size, "the fillet's two pieces: ${body.faces.map { it.name }}")
        pieces.forEach { piece ->
            listOf(-0.4, 0.5).forEach { by ->
                val outcome = Shells.moveFace(body, piece.name, by)
                val moved = assertIs<Outcome.Done<Body>>(outcome, "${piece.name} dragged $by: $outcome").value
                val radius = radiusAt(RADIUS, by)
                assertEquals(emptyList(), BodyCheck.findings(moved, tolerance).map { it.message }, "dragged $by by ${piece.name}")
                assertNear(crossedVolume(radius), checkedProperties(moved).volume, relative = 1e-8, what = "dragged $by by ${piece.name}")
            }
        }
    }

    private companion object {
        const val RADIUS = 3.0
    }
}
