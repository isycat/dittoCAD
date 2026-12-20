package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.ChamferMoves
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A press-pull of a chamfer's face ([Shells.moveFace]) is the chamfer cut again ([ChamferMoves], regression case 381):
 * at every distance, with its own range. Where the chamfer cannot be cut again, as past a pocket that is not carried
 * on, the face still moves alone as far as it did.
 */
class ChamferEntryTest {
    private val tolerance = Tolerance.DEFAULT

    /** [ChamferPullTest]'s post: its rim chamfered [chamfer], a keyway, a pocket in the chamfer and one under its rim. */
    private fun column(chamfer: Double): Body {
        val post = cylinder(RADIUS, 40.0)
        val rim = Blends.edgesBetween(post, FaceName("cylinder.top"), FaceName("cylinder.side0"))
        val cuts = listOf(
            box(20.0, 12.0, 42.0, Vec3(6.5, -6.0, -1.0), "keyway"),
            box(10.0, 5.0, 1.2, Vec3(-5.0, -20.0, 37.0), "tooth"),
            box(18.0, 5.0, 1.5, Vec3(-9.0, -20.0, 33.0), "under"),
        )
        return cuts.fold(Blends.chamfer(post, rim, chamfer, "c").orThrow()) { body, cut -> Booleans.subtract(body, cut).orThrow() }
    }

    private fun cone(body: Body): FaceName = body.faces.single { it.surface is Cone }.name

    /**
     * A block whose top front edge is chamfered, with an L-shaped pocket cut down through the chamfer, which parts it
     * in two: the piece before the pocket chamfered [before], the piece after it [after].
     */
    private fun ell(before: Double, after: Double = before): Body {
        val bevels = listOf(Triple(before, -1.0, 23.5), Triple(after, 21.5, 20.5)).mapIndexed { index, (size, from, length) ->
            val section = Profile.polygon(listOf(Vec2(0.0, 20.0 - size), Vec2(-2.0, 22.0), Vec2(size, 20.0)))
            Solids.extrude(section, Frame(Vec3(from, 0.0, 0.0), Vec3.Y, Vec3.Z), length, "bevel$index").orThrow()
        }
        val outline = Profile.polygon(
            listOf(Vec2(18.0, -1.0), Vec2(24.0, -1.0), Vec2(24.0, 8.0), Vec2(21.0, 8.0), Vec2(21.0, 2.0), Vec2(18.0, 2.0)),
        )
        val pocket = Solids.extrude(outline, Frame(Vec3(0.0, 0.0, 10.0), Vec3.X, Vec3.Y), 12.0, "ell").orThrow()
        return (bevels + pocket).fold(box(40.0, 30.0, 20.0)) { body, cut -> Booleans.subtract(body, cut).orThrow() }
    }

    private fun bevel(body: Body): FaceName = body.faces.filter { face ->
        face.name.value.startsWith("bevel") && (face.surface as? Plane)?.let { abs(it.frame.z.x) < 0.5 } == true
    }
        .minOf { it.name }

    /** Past where a pocket cuts through the rim, either way, where a face moved alone was refused: the column made with that chamfer. */
    @Test
    fun aPressPullOfAChamferGoesOnThroughItsPockets() {
        val body = column(CHAMFER)
        listOf(-2.0, -1.3, -0.5, 0.4, 0.9, 1.5, 2.2).forEach { by ->
            val moved = assertIs<Outcome.Done<Body>>(Shells.moveFace(body, cone(body), by), "moved $by").value
            assertEquals(emptyList(), BodyCheck.findings(moved, tolerance).map { it.message }, "moved $by")
            val native = column(CHAMFER - by * sqrt(2.0))
            assertNear(checkedProperties(native).volume, checkedProperties(moved).volume, what = "the chamfer's face moved $by")
        }
    }

    /** The range is the chamfer's own: in to a micrometre short of taking the whole top, out to where it closes; and past that, refused. */
    @Test
    fun aChamfersRangeRunsFromNothingLeftOfASideToWhereItCloses() {
        val body = column(CHAMFER)
        val closes = CHAMFER / sqrt(2.0)
        val gone = (CHAMFER - RADIUS) / sqrt(2.0)
        val range = Shells.moveRange(body, cone(body))
        assertNear(gone + 1e-3, range.start, what = "in")
        assertNear(closes, range.endInclusive, what = "out")
        val first = assertNotNull(Shells.moveHorizon(body, cone(body)))
        assertNear(gone, first.start, what = "in, before any move")
        assertNear(closes, first.endInclusive, what = "out, before any move")
        val past = assertIs<Outcome.Done<Body>>(Shells.moveFace(body, cone(body), closes + 0.1), "pulled past where it closes").value
        assertTrue(past.faces.none { it.surface is Cone }, "pulled past where it closes, the chamfer is gone")
    }

    /**
     * An L-shaped pocket is not carried on through a chamfer pulled out, so the chamfer is not cut again; the face
     * still moves alone, as it did before chamfers were cut again: the one piece of the chamfer that was pulled, the
     * piece beyond the pocket left as it was. Where it goes no way, the refusal is the chamfer's, which names the
     * pocket's faces.
     */
    @Test
    fun whereAChamferCannotBeCutAgainItsFaceStillMovesAlone() {
        val body = ell(4.0)
        val pulled = bevel(body)
        val chamfer = assertNotNull(ChamferMoves.chamferOf(body, pulled))
        assertEquals(2, chamfer.faces.size, "the pocket parts the chamfer in two")
        val by = 0.3
        assertIs<Outcome.Failed>(ChamferMoves.moved(body, chamfer, by), "cut again, it is refused")
        val moved = assertIs<Outcome.Done<Body>>(Shells.moveFace(body, pulled, by), "alone, it moves").value
        val first = assertNotNull(body.faceNamed(pulled)).bounds.minX < 18.0
        val nativeAt = { distance: Double ->
            val size = 4.0 * (1.0 - distance / (16.0 / hypot(4.0, 4.0)))
            if (first) ell(size, 4.0) else ell(4.0, size)
        }
        assertEquals(emptyList(), BodyCheck.findings(moved, tolerance).map { it.message })
        assertNear(checkedProperties(nativeAt(by)).volume, checkedProperties(moved).volume, what = "the one piece moved $by alone")
        // Further, alone: that piece made with the smaller chamfer, or refused saying what and where.
        when (val far = Shells.moveFace(body, pulled, 2.0)) {
            is Outcome.Done -> assertNear(
                checkedProperties(nativeAt(2.0)).volume,
                checkedProperties(far.value).volume,
                what = "moved 2.0 alone",
            )
            is Outcome.Failed -> assertTrue(far.failure.message.isNotBlank() && far.failure.at.isNotEmpty(), far.failure.message)
        }
    }

    private companion object {
        const val RADIUS = 17.5
        const val CHAMFER = 4.0
    }
}
