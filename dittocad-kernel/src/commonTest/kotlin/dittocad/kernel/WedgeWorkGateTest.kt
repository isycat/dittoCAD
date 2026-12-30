package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.ChamferMoves
import dittocad.kernel.construct.WedgeWork
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WedgeWorkGateTest {
    private val fit = Tolerance.DEFAULT

    private fun chamferedNotchedBlock(): Pair<Body, FaceName> {
        val block = box(30.0, 20.0, 10.0, name = "block")
        val topEdge = Blends.edgesBetween(block, FaceName("block.top"), FaceName("block.side0")).single()
        val chamfered = Blends.chamfer(block, listOf(topEdge), 2.0, "chamfer").orThrow()
        val notch = box(4.0, 6.0, 6.0, Vec3(13.0, -1.0, 6.0), "notch")
        val cut = Booleans.subtract(chamfered, notch).orThrow()
        val face = cut.faces.first { it.name.value.startsWith("chamfer") }.name
        return cut to face
    }

    @Test
    fun defaultChamferMoveSkipsOverlapCountingWhileExplicitWedgeWorkStillRecords() {
        val (base, face) = chamferedNotchedBlock()
        fun unrecordedScans(count: Int): Pair<Long, Body> {
            val others = (1..count).flatMap { i -> box(1.0, 1.0, 1.0, Vec3.X * (100.0 + 2.0 * i), "far$i").faces }
            val stock = Body(base.faces + others)
            val chamfer = assertNotNull(ChamferMoves.chamferOf(stock, face, fit))
            val before = WedgeWork.overlapScans
            val moved = ChamferMoves.moved(stock, chamfer, 0.5, fit).orThrow()
            return (WedgeWork.overlapScans - before) to Body(moved.faces - others.toSet())
        }
        val (scans10, moved10) = unrecordedScans(10)
        val (scans1000, moved1000) = unrecordedScans(1_000)
        assertEquals(0L, scans10, "default move does not run WedgeWork.overlapping")
        assertEquals(0L, scans1000, "default move does not run WedgeWork.overlapping at 1,000 distant boxes")

        val chamfer = assertNotNull(ChamferMoves.chamferOf(base, face, fit))
        val work = WedgeWork()
        val beforeRecorded = WedgeWork.overlapScans
        val recorded = ChamferMoves.moved(base, chamfer, 0.5, fit, work).orThrow()
        assertTrue(WedgeWork.overlapScans - beforeRecorded > 0L, "explicit WedgeWork records overlap scans")
        assertTrue(work.booleans > 0 && work.pairs > 0L, "explicit WedgeWork records booleans and pairs")
        assertEquals(recorded.faces.map { it.name.value }.sorted(), moved10.faces.map { it.name.value }.sorted())
        assertEquals(recorded.faces.map { it.name.value }.sorted(), moved1000.faces.map { it.name.value }.sorted())
        assertNear(checkedProperties(recorded).volume, checkedProperties(moved10).volume, 1e-9)
    }
}
