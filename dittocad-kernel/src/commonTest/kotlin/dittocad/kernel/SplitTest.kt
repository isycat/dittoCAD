package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Splits
import dittocad.kernel.construct.pieces
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Bodies split by an unbounded plane into their connected pieces on each side, and bodies taken apart into their pieces. */
class SplitTest {
    private val cut = FaceName("s.cut")

    @Test
    fun aBlockSplitAcrossIsTwoPiecesEachWithItsCutFace() {
        val split = Splits.byPlane(box(40.0, 30.0, 20.0), Vec3(10.0, 0.0, 0.0), Vec3.X, "s").orThrow()
        assertEquals(1, split.rear.size)
        assertEquals(1, split.front.size)
        assertNear(10.0 * 30.0 * 20.0, checkedProperties(split.rear.single()).volume, what = "behind x = 10")
        assertNear(30.0 * 30.0 * 20.0, checkedProperties(split.front.single()).volume, what = "in front, along the normal")
        listOf(split.rear.single(), split.front.single()).forEach { piece ->
            assertTrue(piece.faces.any { it.name == cut }, "the face on the plane is named after the split")
        }
    }

    @Test
    fun aUSplitAcrossItsArmsIsTwoPiecesInFront() {
        val u = Booleans.subtract(box(40.0, 30.0, 20.0), box(10.0, 30.0, 15.0, Vec3(15.0, 0.0, 5.0), "slot")).orThrow()
        val split = Splits.byPlane(u, Vec3(0.0, 0.0, 10.0), Vec3.Z, "s").orThrow()
        assertEquals(2, split.front.size, "the two arms above z = 10")
        assertEquals(1, split.rear.size, "the base below")
        split.front.forEach { assertNear(15.0 * 30.0 * 10.0, checkedProperties(it).volume, what = "an arm") }
        assertNear(40.0 * 30.0 * 10.0 - 10.0 * 30.0 * 5.0, checkedProperties(split.rear.single()).volume, what = "the base")
    }

    @Test
    fun aCylinderSplitSlantwiseThroughItsMiddleIsTwoHalves() {
        val (r, h) = 10.0 to 30.0
        val split = Splits.byPlane(cylinder(r, h), Vec3(0.0, 0.0, 15.0), Vec3(1.0, 0.0, 1.0), "s").orThrow()
        // A cylinder is the same turned half round its middle, so a plane through its middle halves it whatever its slant.
        listOf(split.rear, split.front).forEach { side ->
            assertNear(PI * r * r * h / 2, checkedProperties(side.single()).volume, relative = 1e-8, what = "a half")
        }
    }

    @Test
    fun aBodyWhollyOnOneSideComesBackAsItWas() {
        val block = box(40.0, 30.0, 20.0)
        val apart = Splits.byPlane(block, Vec3(50.0, 0.0, 0.0), Vec3.X, "s").orThrow()
        assertEquals(emptyList(), apart.front)
        assertEquals(block.faces.map { it.name }.toSet(), apart.rear.single().faces.map { it.name }.toSet())
        assertNear(24000.0, checkedProperties(apart.rear.single()).volume)
        val touching = Splits.byPlane(block, Vec3.ZERO, Vec3.X, "s").orThrow()
        assertEquals(emptyList(), touching.rear, "nothing behind a plane the body only touches")
        assertNear(24000.0, checkedProperties(touching.front.single()).volume)
    }

    @Test
    fun aHollowStaysInThePieceAroundItAndBodiesApartAreSeparatePieces() {
        val hollow = Shells.shell(box(40.0, 30.0, 20.0), 2.0, emptySet(), "h").orThrow()
        assertEquals(1, hollow.pieces().size, "the hollow's walls stay with the outside round them")
        val two = Booleans.union(box(10.0, 10.0, 10.0), box(10.0, 10.0, 10.0, Vec3(20.0, 0.0, 0.0), "b")).orThrow()
        val pieces = two.pieces()
        assertEquals(2, pieces.size)
        pieces.forEach { assertNear(1000.0, checkedProperties(it).volume) }
        val split = Splits.byPlane(hollow, Vec3(0.0, 0.0, 10.0), Vec3.Z, "s").orThrow()
        listOf(split.rear, split.front).forEach { side ->
            assertNear(
                40.0 * 30.0 * 10.0 - 36.0 * 26.0 * 8.0,
                checkedProperties(side.single()).volume,
                what = "an open half of the hollow box",
            )
        }
    }
}
