package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.construct.BatchFits
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.DeMorganShell.cutApart
import dittocad.kernel.construct.DeMorganShell.cutWallBatch
import dittocad.kernel.construct.cutCavity
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

class WallBatchTest {
    private val fit = Tolerance.DEFAULT

    private fun distantFaces(count: Int) = List(count) { i ->
        box(1.0, 1.0, 1.0, Vec3(-4.0 * (i + 1), 0.0, 0.0), "remote$i")
    }.flatMap { it.faces }

    private fun recover(count: Int, distant: Int): Long {
        val blocks = List(count) { i -> box(1.0, 1.0, 1.0, Vec3(4.0 * i, 0.0, 0.0), "block$i") }
        val stock = Body(blocks.flatMap { it.faces })
        val walls = blocks.mapIndexed { i, block ->
            val wall = box(3.0, 3.0, 3.0, Vec3(4.0 * i - 1.0, -1.0, -1.0), "wall$i")
            block.faces to if (i == 0) Body(wall.faces + distantFaces(distant)) else wall
        }
        val seen = mutableListOf<Body>()
        val runs = BooleanWork.runs
        val faces = BooleanWork.faces
        val result = cutWallBatch(stock, walls, BatchFits(fit), joined = { fail("The walls cover the whole cavity") }) { core, item ->
            seen += item.second
            val cut = assertNotNull(cutCavity(core, item.second, fit))
            assertEquals(count - seen.size, cut.shells.size)
            if (cut.isEmpty) core else cut
        }
        val arranged = BooleanWork.faces - faces
        assertEquals(count + 1L, BooleanWork.runs - runs)
        assertEquals(walls.map { it.second }, seen)
        val left = checkedProperties(result)
        assertNear(1.0, left.volume)
        assertNear(blocks.last().properties.centroid, left.centroid)
        return arranged
    }

    @Test
    fun aContactDoesNotMakeTheOtherWallsCutTwice() {
        val sharp = box(1.0, 1.0, 1.0, name = "end")
        val upright = sharp.edges.single { it.midpoint == Vec3(0.0, 0.0, 0.5) }
        val end = Blends.fillet(sharp, listOf(upright), 0.25, "round").orThrow()
        val round = end.faces.single { it.surface is Cylinder }
        val blocks = listOf(4.0, 8.0).map { x -> box(1.0, 1.0, 1.0, Vec3(x, 0.0, 0.0), "block$x") }
        val stock = Body(blocks.flatMap { it.faces } + end.faces)
        val walls = (blocks + end).map { block ->
            val corner = block.bounds.min - Vec3(1.0, 1.0, 1.0)
            block.faces.filter { it !== round } to box(3.0, 3.0, 3.0, corner, "wall${corner.x}")
        }
        val counts = listOf(10, 1000).map { distant ->
            val source = Body(stock.faces + distantFaces(distant))
            var visits = 0
            val lookup = { edge: Edge ->
                visits++
                source.facesOn(edge)
            }
            val runs = BooleanWork.runs
            val result = cutApart(stock, walls, DeMorganShell.HandledWalls(setOf(round), fit, lookup)) { core, group ->
                cutWallBatch(core, group, BatchFits(fit), joined = { it }) { left, item ->
                    assertEquals(walls.last(), item)
                    val cut = assertNotNull(cutCavity(left, item.second, fit))
                    assertTrue(cut.isEmpty)
                    left
                }
            }
            assertEquals(2L, BooleanWork.runs - runs)
            val made = checkedProperties(result)
            assertNear(end.properties.volume, made.volume)
            assertNear(end.properties.centroid, made.centroid)
            visits
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aRejectedCompoundRetriesEachWallOnceInOrder() {
        for (count in listOf(4, 9)) {
            val small = recover(count, 10)
            assertTrue(small > 0)
            assertEquals(small, recover(count, 1000))
        }
    }

    @Test
    fun aGoodCompoundCutsBothSlotsOnceAndKeepsDistantSolids() {
        val plate = box(8.0, 4.0, 2.0)
        val walls = listOf(1.0, 5.0).map { x ->
            val slot = box(1.0, 2.0, 4.0, Vec3(x, 1.0, -1.0), "slot$x")
            slot.faces to slot
        }
        val counts = listOf(10, 1000).map { distant ->
            val far = distantFaces(distant)
            val stock = Body(plate.faces + far)
            val runs = BooleanWork.runs
            val faces = BooleanWork.faces
            val result = cutWallBatch(stock, walls, BatchFits(fit), joined = { it }) { _, _ -> fail("Separated slots cut together") }
            val arranged = BooleanWork.faces - faces
            assertEquals(1L, BooleanWork.runs - runs)
            assertTrue(far.all { result.faceOfName(it.name) === it })
            val local = Body(result.faces - far.toSet())
            assertNear(56.0, checkedProperties(local).volume)
            arranged
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aWallAcrossTheWholeStockLeavesNoSheetToRecover() {
        val fits = BatchFits(Tolerance(1e-3))
        val stock = box(12.0, 4.0, 2.0)
        val counts = listOf(10, 1000).map { distant ->
            val cover = box(14.0, 6.0, 4.0, Vec3(-1.0, -1.0, -1.0), "cover")
            val far = Body(distantFaces(distant))
            val items = listOf(cover.faces to cover, far.faces to far)
            val runs = BooleanWork.runs
            val seen = mutableListOf<Body>()
            val result = cutWallBatch(stock, items, fits, joined = { fail("There is no sheet") }) { core, item ->
                seen += item.second
                core
            }
            assertTrue(result === stock)
            assertEquals(listOf(cover, far), seen)
            BooleanWork.runs - runs
        }
        assertEquals(listOf(1L, 1L), counts)
    }

    @Test
    fun onlyTheSurvivingSheetNeedsTheFinerFit() {
        val sheet = 5e-4
        val wall = { x: Double, z: Double, wide: Double ->
            box(wide, 6.0, 4.0, Vec3(x, -1.0, z), "wall$x").let { it.faces to it }
        }
        val fits = BatchFits(Tolerance(2 * sheet))
        val runs = BooleanWork.runs
        val batches = listOf(listOf(wall(-1.0, sheet, 14.0), wall(20.0, sheet, 1.0)), listOf(wall(1.0, -1.0, 2.0), wall(5.0, -1.0, 2.0)))
        val result = batches.fold(box(12.0, 4.0, 2.0)) { core, walls ->
            cutWallBatch(core, walls, fits, joined = { it }) { _, _ -> fail("The walls are cut together") }
        }
        assertEquals(3L, BooleanWork.runs - runs, "the first batch is cut at the fit and then fine, the second only fine")
        assertNear(8.0 * 4.0 * sheet, checkedProperties(result).volume)
    }
}
