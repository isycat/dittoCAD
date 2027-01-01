package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.ReimprintWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.reimprinted
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A face carried whole across its body, the faces round it meeting it anew: a hole moved across its plate, or made wider. */
class ShiftFaceTest {
    /** A 60 by 40 by 20 plate with a hole of radius 5 down through it at (20, 20). */
    private fun holed(): Body {
        val hole = cylinder(5.0, 40.0, Frame.WORLD.copy(origin = Vec3(20.0, 20.0, -10.0)))
        return Booleans.subtract(box(60.0, 40.0, 20.0), hole).orThrow()
    }

    private fun Body.hole() = faces.single { it.surface is Cylinder }

    @Test
    fun aHoleMovedAcrossItsPlateKeepsItsSizeAndGoesWhereItWasSent() {
        val plate = holed()
        val moved = Shells.shiftFace(plate, plate.hole().name, Vec3(10.0, -5.0, 0.0)).orThrow()
        assertNear(checkedProperties(plate).volume, checkedProperties(moved).volume, 1e-6, "as much plate as before")
        val axis = (moved.hole().surface as Cylinder).frame.origin
        assertEquals(30.0, axis.x, 1e-9)
        assertEquals(15.0, axis.y, 1e-9)
    }

    /**
     * The faces a file's solid holds in places of their own are carried one after another from the solid as read, and
     * each step of a drag of the last carries the ones before it again: a face carried as before is the body made before.
     */
    @Test
    fun aFaceCarriedAgainAsBeforeIsTheBodyMadeBefore() {
        val plate = holed()
        val first = Shells.shiftFace(plate, plate.hole().name, Vec3(10.0, -5.0, 0.0)).orThrow()
        val begun = MoveWork.begun
        assertSame(first, Shells.shiftFace(plate, plate.hole().name, Vec3(10.0, -5.0, 0.0)).orThrow())
        assertEquals(begun, MoveWork.begun, "nothing moved again")
        val further = Shells.shiftFace(plate, plate.hole().name, Vec3(11.0, -5.0, 0.0)).orThrow()
        assertEquals(31.0, (further.hole().surface as Cylinder).frame.origin.x, 1e-9, "carried further, it goes further")
    }

    @Test
    fun aHoleMadeWiderByMovingItsFaceTakesMoreFromThePlate() {
        val plate = holed()
        // The plate's outward normal on the hole's wall points to its axis: moved against it, the hole widens.
        val wider = Shells.moveFace(plate, plate.hole().name, -2.0).orThrow()
        assertNear(60.0 * 40.0 * 20.0 - PI * 7.0 * 7.0 * 20.0, checkedProperties(wider).volume, 1e-6, "a hole of radius 7")
    }

    @Test
    fun aHoleSentWhollyOutOfItsPlateLeavesThePlateWhole() {
        val plate = holed()
        val moved = Shells.shiftFace(plate, plate.hole().name, Vec3(50.0, 0.0, 0.0)).orThrow()
        assertNear(60.0 * 40.0 * 20.0, checkedProperties(moved).volume, 1e-6, "the whole plate")
        assertEquals(6, moved.faces.size, "a plain block's faces")
    }

    /**
     * Sent 17 to the side the hole's middle lies 3 from the plate's side, which cuts it: no stretching of the faces
     * round it gives that, and a file's solid refused its holes moved so. The hole is bored again where it is sent.
     */
    @Test
    fun aHoleSentPartWayOutOfItsPlateLeavesANotchInItsSide() {
        val plate = holed()
        val moved = Shells.shiftFace(plate, plate.hole().name, Vec3(0.0, -17.0, 0.0)).orThrow()
        val within = 25.0 * (PI - acos(3.0 / 5.0)) + 3.0 * 4.0
        assertNear(60.0 * 40.0 * 20.0 - within * 20.0, checkedProperties(moved).volume, 1e-6, "the plate less the part of the hole in it")
        assertEquals(plate.hole().name, moved.hole().name, "the wall keeps its name")
        assertEquals(3.0, (moved.hole().surface as Cylinder).frame.origin.y, 1e-9)
    }

    /** Two pockets 2 apart, as a file's part holds two magnets: one sent 4 towards the other runs into it. */
    @Test
    fun aPocketSentIntoTheOneBesideItRunsIntoIt() {
        val pocket = { x: Double, name: String -> cylinder(5.0, 20.0, Frame.WORLD.copy(origin = Vec3(x, 20.0, 10.0)), name) }
        val cut = { first: Double -> Booleans.subtract(box(60.0, 40.0, 20.0), pocket(first, "first")).orThrow() }
        val plate = Booleans.subtract(cut(20.0), pocket(32.0, "second")).orThrow()
        val wall = plate.faces.single { (it.surface as? Cylinder)?.frame?.origin?.x == 20.0 }
        val moved = Shells.shiftFace(plate, wall.name, Vec3(4.0, 0.0, 0.0)).orThrow()
        val both = Booleans.subtract(cut(24.0), pocket(32.0, "second")).orThrow()
        assertNear(checkedProperties(both).volume, checkedProperties(moved).volume, 1e-6, "the plate less both pockets where they now are")
        assertEquals(24.0, (moved.faces.single { it.name == wall.name }.surface as Cylinder).frame.origin.x, 1e-9)
    }

    /** Under the boss the hole would open into nothing: its mouth closed, it is no hole of the plate's any more. */
    @Test
    fun aHoleSentUnderABossIsRefused() {
        val plate = Booleans.union(holed(), box(10.0, 10.0, 10.0, Vec3(30.0, 15.0, 20.0), "boss")).orThrow()
        val hole = plate.faces.single { it.surface is Cylinder }
        assertIs<Outcome.Failed>(Shells.shiftFace(plate, hole.name, Vec3(10.0, 0.0, 0.0)), "the boss would close its mouth")
    }

    private fun within(radius: Double, inside: Double): Double = when {
        inside <= -radius -> 0.0
        inside >= radius -> PI * radius * radius
        else -> radius * radius * acos(-inside / radius) + inside * sqrt(radius * radius - inside * inside)
    }

    @Test
    fun aThroughHoleAndAPocketLeaveThePlateAtExternalTangency() {
        val pocket = cylinder(5.0, 20.0, Frame.WORLD.copy(origin = Vec3(20.0, 20.0, 10.0)))
        val blind = Booleans.subtract(box(60.0, 40.0, 20.0), pocket).orThrow()
        for ((plate, depth) in listOf(holed() to 20.0, blind to 10.0)) {
            val wall = plate.hole().name
            for (step in 1..29) {
                val moved = Shells.shiftFace(plate, wall, -Vec3.Y * step.toDouble()).orThrow()
                val volume = 60.0 * 40.0 * 20.0 - depth * within(5.0, 20.0 - step)
                assertNear(volume, checkedProperties(moved).volume, what = "depth $depth at $step")
                if (step >= 25) assertEquals(6, moved.faces.size)
            }
        }
    }

    @Test
    fun bothHalvesOfAHoleCanLeaveThroughASideOrACorner() {
        val hole = cylinder(8.0, 40.0, Frame.WORLD.copy(origin = Vec3(70.0, 20.0, -10.0)))
        val plate = box(70.0, 40.0, 20.0)
        val block = box(40.0, 40.0, 20.0, Vec3.X * 70.0)
        sweepHalf(plate, hole, Vec3.X)
        sweepHalf(block, hole, -Vec3.X)
    }

    private fun sweepHalf(stock: Body, hole: Body, outward: Vec3) {
        val part = Booleans.subtract(stock, hole).orThrow()
        val wall = part.hole().name
        val volume = checkedProperties(stock).volume
        for (step in 1..29) {
            val along = within(8.0, 20.0 - step) / 2
            val offsets = listOf(outward to within(8.0, -step.toDouble()), Vec3.Y to along, -Vec3.Y to along)
            for ((direction, area) in offsets) {
                val moved = Shells.shiftFace(part, wall, direction * step.toDouble()).orThrow()
                assertNear(volume - 20.0 * area, checkedProperties(moved).volume, what = "$direction at $step")
                if (area == 0.0) assertEquals(6, moved.faces.size)
            }
        }
    }

    @Test
    fun aTangentHoleOnlyReachesItsOwnPlate() {
        val part = holed()
        val picked = part.hole()
        fun work(count: Int): Pair<Long, Long> {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 + it * 2.0), "other$it").faces }
            val group = Body(part.faces + far)
            val measured = ReimprintWork.measured
            val reached = ReimprintWork.reachedAsked
            val moved = assertNotNull(reimprinted(group, picked, -Vec3.Y * 25.0, Tolerance.DEFAULT))
            assertEquals(6 + far.size, moved.faces.size)
            assertSame(far.last(), moved.faceCalled(far.last().name))
            return (ReimprintWork.measured - measured) to (ReimprintWork.reachedAsked - reached)
        }
        val small = work(10)
        assertTrue(small.first > 0)
        assertEquals(small, work(1000))
    }
}
