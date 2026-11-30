package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BooleanTest {
    @Test
    fun overlappingBoxesUnite() {
        val result = Booleans.union(
            box(10.0, 10.0, 10.0),
            box(10.0, 10.0, 10.0, Vec3(5.0, 5.0, 5.0), "other"),
        ).orThrow()
        assertSolid(result, 2000.0 - 125.0, 2 * 600.0 - 6 * 25.0, faces = 12)
    }

    @Test
    fun overlappingBoxesIntersect() {
        val result = Booleans.intersect(
            box(10.0, 10.0, 10.0),
            box(10.0, 10.0, 10.0, Vec3(5.0, 5.0, 5.0), "other"),
        ).orThrow()
        assertSolid(result, 125.0, 150.0, faces = 6, centroid = Vec3(7.5, 7.5, 7.5))
    }

    /**
     * An intersection nobody waits on stops where it is told it is wanted no more, asked as each pair of faces is met:
     * no outcome then, and never a failure. A search for where parts collide drops a pair so (Wabeco's bore against its
     * thread ran 45 s with no way to stop it). The work is counted on a second asking: what the first works out of
     * the boxes' planes is kept for any that ask again, and an asking dropped half way through the first's work was
     * let finish where the rest had already been done, as on Wasm after other tests.
     */
    @Test
    fun anIntersectionWantedNoMoreIsDroppedOnTheWay() {
        val one = box(10.0, 10.0, 10.0)
        val other = box(10.0, 10.0, 10.0, Vec3(5.0, 5.0, 5.0), "other")
        Booleans.intersect(one, other) { true }
        var asks = 0
        val whole = Booleans.intersect(one, other) { ++asks > 0 }
        assertSolid(assertNotNull(whole).orThrow(), 125.0, 150.0, faces = 6, centroid = Vec3(7.5, 7.5, 7.5))
        assertTrue(asks > 1, "asked through the work: $asks")
        var left = asks / 2
        assertNull(Booleans.intersect(one, other) { left-- > 0 }, "dropped half way")
    }

    @Test
    fun aCornerIsCutFromABox() {
        val result = Booleans.subtract(
            box(10.0, 10.0, 10.0),
            box(10.0, 10.0, 10.0, Vec3(5.0, 5.0, 5.0), "cutter"),
        ).orThrow()
        assertSolid(result, 1000.0 - 125.0, 600.0, faces = 9)
    }

    @Test
    fun aThroughHoleIsDrilled() {
        val plate = box(60.0, 40.0, 20.0)
        val drill = cylinder(6.0, 40.0, Frame(Vec3(30.0, 20.0, -10.0), Vec3.X, Vec3.Y), "drill")
        val result = Booleans.subtract(plate, drill).orThrow()
        val r = 6.0
        assertSolid(
            result,
            60.0 * 40.0 * 20.0 - PI * r * r * 20.0,
            2 * (60.0 * 40.0 + 40.0 * 20.0 + 60.0 * 20.0) - 2 * PI * r * r + 2 * PI * r * 20.0,
            faces = 7,
            centroid = Vec3(30.0, 20.0, 10.0),
        )
    }

    @Test
    fun aFaceThatOnlyLosesAreaKeepsItsNameAndOneSplitInTwoNamesItsPieces() {
        val drilled = Booleans.subtract(
            box(60.0, 40.0, 20.0),
            cylinder(6.0, 40.0, Frame(Vec3(30.0, 20.0, -10.0), Vec3.X, Vec3.Y), "drill"),
        ).orThrow()
        assertTrue(
            listOf("box.top", "box.bottom", "drill.side0").all { name ->
                drilled.faces.any { it.name.value == name }
            },
        )
        val slotted = Booleans.subtract(
            box(60.0, 40.0, 20.0),
            box(10.0, 50.0, 30.0, Vec3(25.0, -5.0, 10.0), "slot"),
        ).orThrow()
        val topPieces = slotted.faces.filter { FaceName("box.top") in it.origins }
        assertEquals(2, topPieces.size)
        assertTrue(topPieces.all { it.name.value.startsWith("box.top~") }, "${topPieces.map { it.name }}")
    }

    @Test
    fun coplanarFacesMergeIntoOneBox() {
        val result = Booleans.union(
            box(60.0, 40.0, 10.0),
            box(60.0, 40.0, 20.0, Vec3(0.0, 0.0, 10.0), "upper"),
        ).orThrow()
        assertSolid(result, 60.0 * 40.0 * 30.0, 2 * (60.0 * 40.0 + 40.0 * 30.0 + 60.0 * 30.0), faces = 6)
    }

    @Test
    fun aPocketFlushWithTheTopIsCut() {
        val result = Booleans.subtract(
            box(60.0, 40.0, 20.0),
            box(20.0, 20.0, 10.0, Vec3(20.0, 10.0, 10.0), "pocket"),
        ).orThrow()
        assertSolid(result, 48000.0 - 4000.0, 2 * (2400.0 + 800.0 + 1200.0) + 4 * 200.0, faces = 11)
    }

    @Test
    fun aCylinderOnTheOtherSideKeepsTheTargetIntact() {
        val plate = box(10.0, 10.0, 10.0)
        val result = Booleans.subtract(plate, cylinder(2.0, 5.0, Frame(Vec3(30.0, 0.0, 0.0), Vec3.X, Vec3.Y))).orThrow()
        assertTrue(result === plate)
    }
}
