package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.cutCavity
import dittocad.kernel.construct.sharedWalls
import dittocad.kernel.construct.slab
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SharedWallTest {
    @Test
    fun theCavityLeavesAWallNarrowerThanTheImportMargin() {
        val margin = LOOSEST_FIT * FIT_MARGIN
        val wall = (margin + LOOSEST_FIT) / 2
        val stock = box(10.0, 10.0, 10.0)
        val cavity = box(8.0, 8.0, 8.0, Vec3(wall, 1.0, 1.0), "inner")
        val made = assertNotNull(cutCavity(stock, cavity, Tolerance(linear = margin)))
        assertNear(1000.0 - 512.0, checkedProperties(made).volume)
        assertEquals(Containment.INSIDE, made.locate(Vec3(wall / 2, 5.0, 5.0), Tolerance.DEFAULT))
        assertEquals(Containment.OUTSIDE, made.locate(Vec3(wall * 2, 5.0, 5.0), Tolerance.DEFAULT))
    }

    @Test
    fun eachSideBetweenTwoRoundsIsCutOnce() {
        val block = box(40.0, 30.0, 20.0)
        val uprights = (0..3).flatMap { Blends.edgesBetween(block, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }
        val rounded = Blends.fillet(block, uprights, 5.0, "round").orThrow()
        val sides = rounded.faces.filter { it.bounds.size.z >= 20.0 - Tolerance.DEFAULT.linear }
        val regions = sides.filter { it.surface is Cylinder }.map { round ->
            listOf(round) + rounded.facesBeside(round).filter { it in sides }
        }
        assertEquals(4, regions.size)
        for (size in listOf(10, 1000)) {
            val others = (1..size).map { box(1.0, 1.0, 1.0, Vec3.X * (50.0 + it * 2), "other$it").faces.take(2) }
            val wall = sharedWalls(regions + others).single()
            assertEquals(regions.indices.toList(), wall.regions)
            assertEquals(sides.size, wall.faces.size)
            assertEquals(sides.toSet(), wall.faces.toSet())
            val tool = assertNotNull(wall.slab(2.0, Tolerance.DEFAULT))
            val outside = 40.0 * 30.0 - (4 - PI) * 25.0
            val inside = 36.0 * 26.0 - (4 - PI) * 9.0
            assertNear((outside - inside) * 20.0, checkedProperties(tool).volume)
        }
    }

    @Test
    fun aSharedPlaneDoesNotIntroduceANewCorner() {
        val block = box(10.0, 10.0, 10.0)
        val top = assertNotNull(block.faceNamed(FaceName("box.top")))
        val sides = (0..1).map { assertNotNull(block.faceNamed(FaceName("box.side$it"))) }
        assertTrue(sharedWalls(sides.map { listOf(it, top) }).isEmpty())
    }
}
