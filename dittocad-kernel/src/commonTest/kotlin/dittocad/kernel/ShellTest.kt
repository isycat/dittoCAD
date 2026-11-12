package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Offsets that move every face along its normal, and shells hollowed by them, against hand-worked volumes. */
class ShellTest {
    private fun block() = box(40.0, 30.0, 20.0)

    @Test
    fun aBlockOrACylinderOffsetGrowsOrShrinksByItsDistanceOnEverySide() {
        assertNear(44.0 * 34.0 * 24.0, checkedProperties(Shells.offset(block(), 2.0).orThrow()).volume, what = "out by 2")
        assertNear(36.0 * 26.0 * 16.0, checkedProperties(Shells.offset(block(), -2.0).orThrow()).volume, what = "in by 2")
        assertNear(
            PI * 11.0 * 11.0 * 32.0,
            checkedProperties(Shells.offset(cylinder(10.0, 30.0), 1.0).orThrow()).volume,
            what = "a cylinder out by 1",
        )
        assertNear(PI * 9.0 * 9.0 * 28.0, checkedProperties(Shells.offset(cylinder(10.0, 30.0), -1.0).orThrow()).volume, what = "in by 1")
    }

    /**
     * A frustum turned from a trapezoid, radius 10 at its foot and 6 at its top 8 up: its side moves out by d along its
     * normal, so its radius at each height grows by d/cos of its half-angle, and its ends move out by d.
     */
    @Test
    fun aFrustumsSideMovesAlongItsSlantedNormal() {
        val (bottom, top, height, d) = listOf(10.0, 6.0, 8.0, 1.0)
        val trapezoid = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(bottom, 0.0)),
                    Segment.LineTo(Vec2(top, height)),
                    Segment.LineTo(Vec2(0.0, height)),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val frustum = Solids.revolve(
            trapezoid,
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "f",
        ).orThrow()
        val slope = (top - bottom) / height
        val grow = d * sqrt(1.0 + slope * slope)
        // ∫ π (r(z))² dz from -d to height + d, r(z) = bottom + grow + slope z.
        val radius = { z: Double -> bottom + grow + slope * z }
        val integral = { z: Double -> PI * radius(z) * radius(z) * radius(z) / (3 * slope) }
        assertNear(
            integral(height + d) - integral(-d),
            checkedProperties(Shells.offset(frustum, d).orThrow()).volume,
            what = "the frustum out by 1",
        )
    }

    @Test
    fun aBlockShelledKeepsItsWallsAndOpensWhereAFaceIsTakenOff() {
        val closed = Shells.shell(block(), 2.0, emptySet(), "s").orThrow()
        assertNear(40.0 * 30.0 * 20.0 - 36.0 * 26.0 * 16.0, checkedProperties(closed).volume, what = "a closed shell")
        assertEquals(2, closed.shells.size, "the outside and the hollow's walls")
        val open = Shells.shell(block(), 2.0, setOf(FaceName("box.top")), "s").orThrow()
        assertNear(40.0 * 30.0 * 20.0 - 36.0 * 26.0 * 18.0, checkedProperties(open).volume, what = "open at the top")
        assertEquals(1, open.shells.size)
        val rim = open.faces.single { it.name == FaceName("box.top") }
        assertEquals(2, rim.loops.size, "the top is left a rim round the opening")
        assertTrue(
            open.faces.any {
                it.name == FaceName("s.box.bottom")
            },
            "the hollow's floor is named after the shell and the face below it",
        )
    }

    @Test
    fun aBoxWithRoundedUprightEdgesShellsIntoWallsOfOneThicknessRoundTheCorners() {
        val (r, t) = 5.0 to 2.0
        val body = block()
        val upright = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }
        val rounded = Blends.fillet(body, upright, r, "f").orThrow()
        val area = { w: Double, l: Double, radius: Double -> w * l - (4 - PI) * radius * radius }
        val shelled = Shells.shell(rounded, t, setOf(FaceName("box.top")), "s").orThrow()
        assertNear(
            area(40.0, 30.0, r) * 20.0 - area(40.0 - 2 * t, 30.0 - 2 * t, r - t) * (20.0 - t),
            checkedProperties(shelled).volume,
            what = "the hollow's corners rounded at r − t",
        )
    }

    private fun uprights(body: Body) =
        (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }

    private fun rim(body: Body, end: String) = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.$end"), FaceName("box.side$it")) }

    /**
     * Report 347: a sketch extruded, its edges filleted, then shelled, whole or with a face taken off, was refused with
     * "an offset that closes a curved face up ... is not built yet". A fillet no larger than the walls are thick closes
     * up inside the hollow: its two faces meet there in a sharp edge, as they would had the edge never been rounded, so
     * the hollow is the block's own, 3 in from every side, whatever was rounded outside: the upright edges, the top
     * rim, or every edge with a ball at each corner; at a radius of 2 under walls of 3, and at 3, where it just closes.
     */
    @Test
    fun aFilletNoLargerThanTheWallsCloseUpIntoTheHollowsSharpEdges() {
        val block = block()
        val rounded = { radius: Double ->
            mapOf(
                "the upright edges" to uprights(block),
                "the top rim" to rim(block, "top"),
                "every edge" to uprights(block) + rim(block, "top") + rim(block, "bottom"),
            ).mapValues { (_, edges) -> Blends.fillet(block, edges, radius, "f").orThrow() }
        }
        listOf(2.0, 3.0).forEach { radius ->
            rounded(radius).forEach { (what, body) ->
                val outside = checkedProperties(body).volume
                val closed = Shells.shell(body, 3.0, emptySet(), "s").orThrow()
                assertNear(outside - 34.0 * 24.0 * 14.0, checkedProperties(closed).volume, what = "$what rounded $radius, shelled whole")
                assertEquals(2, closed.shells.size, "the outside and the hollow's walls")
                val walls = closed.faces.count { it.name.value.startsWith("s.") }
                assertEquals(6, walls, "the hollow of $what rounded $radius has six flat walls")
                val open = Shells.shell(body, 3.0, setOf(FaceName("box.bottom")), "s").orThrow()
                assertNear(outside - 34.0 * 24.0 * 17.0, checkedProperties(open).volume, what = "$what rounded $radius, open below")
            }
        }
    }

    /**
     * A pin of radius 2 standing 5 on the block is eaten by walls 3 thick: the hollow is the block's alone, and the pin
     * stays solid. A hole of radius 2 through the block is filled by an offset of 3 outwards: the block grown, whole.
     */
    @Test
    fun aPinThinnerThanTheWallsStaysSolidAndAHoleNarrowerThanAnOffsetIsFilled() {
        val pin = cylinder(2.0, 5.0, Frame(Vec3(20.0, 15.0, 20.0), Vec3.X, Vec3.Y), "pin")
        val pinned = Booleans.union(block(), pin).orThrow()
        val shelled = Shells.shell(pinned, 3.0, emptySet(), "s").orThrow()
        assertNear(24000.0 + PI * 4.0 * 5.0 - 34.0 * 24.0 * 14.0, checkedProperties(shelled).volume, what = "the pinned block shelled")
        val drill = cylinder(2.0, 30.0, Frame(Vec3(20.0, 15.0, -5.0), Vec3.X, Vec3.Y), "hole")
        val drilled = Booleans.subtract(block(), drill).orThrow()
        assertNear(46.0 * 36.0 * 26.0, checkedProperties(Shells.offset(drilled, 3.0).orThrow()).volume, what = "the drilled block out by 3")
    }

    /** An offset inwards by more than half a block's height would turn it inside out; one that eats a whole rod leaves nothing. */
    @Test
    fun anOffsetThatTurnsABodyInsideOutOrLeavesNothingIsRefused() {
        val inverted = assertIs<Outcome.Failed>(Shells.offset(box(40.0, 30.0, 10.0), -6.0))
        assertTrue("not built yet" in inverted.failure.message, inverted.failure.message)
        val eaten = assertIs<Outcome.Failed>(Shells.offset(cylinder(2.0, 30.0), -3.0))
        assertEquals(FailureKind.INVALID_INPUT, eaten.failure.kind, eaten.failure.message)
        assertTrue("leaves nothing" in eaten.failure.message, eaten.failure.message)
    }
}
