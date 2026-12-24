package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.construct.DeMorganShell.cutWallBatch
import dittocad.kernel.construct.cutCavity
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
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
        val result = cutWallBatch(stock, walls, fit, joined = { fail("The walls cover the whole cavity") }) { core, item ->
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
            val result = cutWallBatch(stock, walls, fit, joined = { it }) { _, _ -> fail("Separated slots cut together") }
            val arranged = BooleanWork.faces - faces
            assertEquals(1L, BooleanWork.runs - runs)
            assertTrue(far.all { result.faceOfName(it.name) === it })
            val local = Body(result.faces - far.toSet())
            assertNear(56.0, checkedProperties(local).volume)
            arranged
        }
        assertEquals(counts.first(), counts.last())
    }
}
