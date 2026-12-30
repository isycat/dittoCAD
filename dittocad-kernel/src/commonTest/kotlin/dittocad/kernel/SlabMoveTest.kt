package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.MEETS_ANEW
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.ShiftMove
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * A flat face whose walls run on along the move goes through whatever it meets, by the slab it sweeps (the door stop's
 * magnet block: an end pushed 2 mm into a magnet pocket and a side pushed past the pockets' floors were refused, "the
 * edge between ... would cross the edge between ..." and "an offset that closes faces up").
 */
class SlabMoveTest {
    private val upright = Frame(Vec3(7.0, 15.0, -10.0), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0))

    /** A 40 × 30 × 20 block with a hole of radius 4 down through it on (7, 15): 3 from the wall x = 0. */
    private val drilled: Body = Booleans.subtract(
        Solids.box(Vec3(40.0, 30.0, 20.0), "block").orThrow(),
        Solids.cylinder(RADIUS, 40.0, "hole", upright).orThrow(),
    ).orThrow()

    private val wall = FaceName("block.side3")

    @Test
    fun anEdgeAcrossTheBoreRefusesBeforeTheBodyIsAssembled() {
        val fit = Tolerance.DEFAULT
        val failures = listOf(10, 1000).map { count ->
            val away = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.Z * (22.0 + it * 2.0), "away$it").faces }
            val body = Body(drilled.faces + away)
            fun move(by: Double) = Resurfacing(body, ShiftMove(setOf(wall), Vec3.X * by, fit, body.bounds.size.length), fit).result()
            val before = MoveWork.bodiesAssembled
            val failed = assertFailsWith<FailureException> { move(5.0) }.failure
            assertEquals(0L, MoveWork.bodiesAssembled - before)
            assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, failed.kind)
            assertTrue(failed.message.startsWith(MEETS_ANEW) && "would cross" in failed.message, failed.message)
            assertTrue(wall in failed.faces)
            assertEquals(5.0, failed.at.single().x, fit.linear)
            val moved = move(2.0)
            assertEquals(1L, MoveWork.bodiesAssembled - before)
            assertEquals(2.0, checkNotNull(moved.faceCalled(wall)).bounds.center.x, fit.linear)
            failed
        }
        assertEquals(failures.first(), failures.last())
    }

    /**
     * The wall pushed in 5 stands 2 short of the hole's middle: the hole is a notch in it, the wall in two pieces either
     * side that both answer to its name, and of the hole what lies past the wall is left, the circle less its segment.
     */
    @Test
    fun aWallPushedIntoAHoleOpensItToANotch() {
        val moved = Shells.moveFace(drilled, wall, -5.0).orThrow()
        val pieces = moved.faces.filter { wall in it.origins }
        assertEquals(listOf("block.side3#0", "block.side3#1"), pieces.map { it.name.value })
        val (r, d) = RADIUS to 2.0
        val left = PI * r * r - (r * r * acos(d / r) - d * sqrt(r * r - d * d))
        assertNear(35.0 * 30.0 * 20.0 - left * 20.0, checkedProperties(moved).volume, relative = 1e-9, what = "the block less the notch")
    }

    /** Pushed in 12 the wall is past the hole, which is gone: a plain block, the wall one face again under its name. */
    @Test
    fun aWallPushedPastAHoleTakesItAway() {
        val moved = Shells.moveFace(drilled, wall, -12.0).orThrow()
        assertEquals(6, moved.faces.size)
        assertEquals(listOf(wall), moved.faces.filter { wall in it.origins }.map { it.name })
        assertNear(28.0 * 30.0 * 20.0, checkedProperties(moved).volume, relative = 1e-9, what = "the block 28 long")
    }

    /**
     * A blind hole 18 deep from the top leaves a floor 2 thick over the bottom. The bottom pushed in 3 takes the floor:
     * the hole goes through a block 17 high.
     */
    @Test
    fun aFacePushedPastABlindHolesFloorOpensTheHole() {
        val sunk = Frame(Vec3(20.0, 15.0, 2.0), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0))
        val block = Solids.box(Vec3(40.0, 30.0, 20.0), "block").orThrow()
        val blind = Booleans.subtract(block, Solids.cylinder(RADIUS, 30.0, "hole", sunk).orThrow()).orThrow()
        val moved = Shells.moveFace(blind, FaceName("block.bottom"), -3.0).orThrow()
        assertEquals(blind.faces.size - 1, moved.faces.size, "the hole's floor is gone")
        val drilledThrough = (40.0 * 30.0 - PI * RADIUS * RADIUS) * 17.0
        assertNear(drilledThrough, checkedProperties(moved).volume, relative = 1e-9, what = "17 high, drilled through")
    }

    /** The floor of that hole pushed 3 down goes right through the 2 under it: the hole is open, its floor gone, the block as high. */
    @Test
    fun aHolesFloorPushedThroughTheBottomOpensTheHole() {
        val sunk = Frame(Vec3(20.0, 15.0, 2.0), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0))
        val block = Solids.box(Vec3(40.0, 30.0, 20.0), "block").orThrow()
        val blind = Booleans.subtract(block, Solids.cylinder(RADIUS, 30.0, "hole", sunk).orThrow()).orThrow()
        val floor = blind.faces.single { it.name.value.startsWith("hole") && it.surface is Plane }
        val moved = Shells.moveFace(blind, floor.name, -3.0).orThrow()
        assertEquals(blind.faces.map { it.name }.toSet() - floor.name, moved.faces.map { it.name }.toSet(), "the hole's floor is gone")
        assertNear((40.0 * 30.0 - PI * RADIUS * RADIUS) * 20.0, checkedProperties(moved).volume, relative = 1e-9, what = "drilled through")
    }

    /** A cylindrical sector with a shallow air pocket on its side pushed inward past the pocket cleanly removes it. */
    @Test
    fun aCylinderWithAShallowRecessPushedPastItRemovesTheRecess() {
        val cyl = Solids.cylinder(10.0, 20.0, "cyl").orThrow()
        val half = Solids.box(Vec3(24.0, 12.0, 24.0), "half", Frame.WORLD.copy(origin = Vec3(-12.0, 0.0, -2.0))).orThrow()
        val sector = Booleans.intersect(cyl, half).orThrow()
        val pocket = Solids.box(Vec3(4.0, 2.0, 4.0), "pocket", Frame.WORLD.copy(origin = Vec3(-2.0, 9.8, 8.0))).orThrow()
        val recessed = Booleans.subtract(sector, pocket).orThrow()
        val wall = recessed.faces.single { it.surface is Cylinder && it.loops.size == 2 }
        val moved = Shells.moveFace(recessed, wall.name, -0.5).orThrow()
        assertNear(0.5 * PI * 9.5 * 9.5 * 20.0, checkedProperties(moved).volume, relative = 1e-9, what = "half cylinder of radius 9.5")
    }

    /** A flat ledge pulled out just past where a tangent fillet begins clears the graze cleanly without defects. */
    @Test
    fun aPlanarStepPulledJustPastATangentFilletStartMovesCleanly() {
        val base = Solids.box(Vec3(10.0, 10.0, 10.0), "base").orThrow()
        val topSide = Blends.edgesBetween(base, FaceName("base.top"), FaceName("base.side1"))
        val filleted = Blends.fillet(base, topSide, 1.0, "f").orThrow()
        val ledge = Solids.box(Vec3(4.0, 4.0, 8.5), "ledge", Frame.WORLD.copy(origin = Vec3(10.0, 3.0, 0.0))).orThrow()
        val joined = Booleans.union(filleted, ledge).orThrow()
        val topLedge = joined.faces.single { it.name.value == "ledge.top" }
        val before = checkedProperties(joined).volume
        val moved = Shells.moveFace(joined, topLedge.name, 0.502).orThrow()
        assertTrue(checkedProperties(moved).volume > before + 4.0 * 4.0 * 0.5, "ledge raised cleanly past fillet tangent start")
    }

    /** A conical bevel between two coaxial end faces pushed past where they meet pinches cleanly into their circle. */
    @Test
    fun aConeBevelSectorPushedPastItsEndWallMeetingPinchesCleanly() {
        val revFrame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val lipOutline = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(9.0, 0.0), Vec2(7.0, 5.0), Vec2(6.7, 5.2), Vec2(0.0, 5.2)))
        val cleanOutline = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(9.0, 0.0), Vec2(6.92, 5.2), Vec2(0.0, 5.2)))
        val slice = Solids.box(Vec3(4.0, 12.0, 8.0), "slice", Frame.WORLD.copy(origin = Vec3(-2.0, 0.0, -1.0))).orThrow()
        val withLip = Booleans.intersect(Solids.revolve(lipOutline, revFrame, axis, 2.0 * PI, "lip").orThrow(), slice).orThrow()
        val expected = Booleans.intersect(Solids.revolve(cleanOutline, revFrame, axis, 2.0 * PI, "clean").orThrow(), slice).orThrow()
        val bevel = withLip.faces.single { it.surface is Cone && it.bounds.minZ > 4.5 }
        val moved = Shells.moveFace(withLip, bevel.name, 0.5).orThrow()
        assertNear(checkedProperties(expected).volume, checkedProperties(moved).volume, relative = 1e-9)
        assertEquals(1, moved.faces.count { it.surface is Cone }, "lip bevel pinched away leaving only the outer cone")
    }

    /**
     * A chamfered through-bore with a cross-hole widened by more than its end chamfers are wide: the chamfers ride along at
     * their width (owner, 2026-12-03), in one shell.
     */
    @Test
    fun aChamferedBoreWithACrossHoleWidensCleanlyPastItsChamfers() {
        val revFrame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val nutProfile = Profile.polygon(
            listOf(Vec2(1.0, -2.5), Vec2(1.4, -2.9), Vec2(4.0, -2.9), Vec2(4.0, 2.9), Vec2(1.4, 2.9), Vec2(1.0, 2.5)),
        )
        val nut = Solids.revolve(nutProfile, revFrame, axis, 2.0 * PI, "nut").orThrow()
        val cross = Solids.cylinder(0.5, 10.0, "cross", Frame(Vec3(-5.0, 0.0, 0.8), Vec3.Y, Vec3.Z)).orThrow()
        val body = Booleans.subtract(nut, cross).orThrow()
        val bore = body.faces.single { it.surface is Cylinder && !it.forward && (it.surface as Cylinder).radius > 0.9 }
        val moved = Shells.moveFace(body, bore.name, -0.5).orThrow()
        assertEquals(1, moved.shells.size, "no detached chamfer skin left behind")
        val widenedProfile = Profile.polygon(
            listOf(Vec2(1.5, -2.5), Vec2(1.9, -2.9), Vec2(4.0, -2.9), Vec2(4.0, 2.9), Vec2(1.9, 2.9), Vec2(1.5, 2.5)),
        )
        val widened = Booleans.subtract(Solids.revolve(widenedProfile, revFrame, axis, 2.0 * PI, "wide").orThrow(), cross).orThrow()
        assertNear(checkedProperties(widened).volume, checkedProperties(moved).volume, relative = 1e-6)
    }

    private companion object {
        const val RADIUS = 4.0
    }
}
