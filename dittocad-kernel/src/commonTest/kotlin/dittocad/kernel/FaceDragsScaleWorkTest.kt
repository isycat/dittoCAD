package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.ChamferChains
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SweptVolumes
import dittocad.kernel.construct.WidenedBoss
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class FaceDragsScaleWorkTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun sweptVolumePushInPreservesDescentAndScalesAcrossUnrelatedBoxes() {
        val small = sweptVolumeWork(10)
        val large = sweptVolumeWork(1_000)
        assertEquals(small, large, "SweptVolumes boundary checks must stay constant across unrelated solids")
    }

    private fun sweptVolumeWork(unrelatedCount: Int): Long {
        val box = Solids.box(Vec3(8.0, 4.0, 4.0), "box").orThrow()
        val extras = List(unrelatedCount) { i ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", Frame(Vec3(20.0 + 2.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        }
        val stock = Body(box.faces + extras.flatMap { it.faces })
        val checksBefore = CheckWork.boundaryReads
        val moved = SweptVolumes.moved(stock, FaceName("box.top"), -1.0, fit)
        val checks = CheckWork.boundaryReads - checksBefore
        assertEquals(8.0 * 4.0 * 3.0 + unrelatedCount, MassProperties.of(moved).volume, 1e-4)
        return checks
    }

    @Test
    fun widenedBossStaysConstantAcrossTenAndOneThousandUnrelatedBoxes() {
        val small = widenedBossWork(10)
        val large = widenedBossWork(1_000)
        assertEquals(small, large, "WidenedBoss boundary checks must not grow with unrelated solids")
    }

    private fun widenedBossWork(unrelatedCount: Int): Long {
        val plate = Solids.box(Vec3(10.0, 10.0, 2.0), "plate").orThrow()
        val boss = Solids.cylinder(2.0, 3.0, "boss", Frame(Vec3(5.0, 5.0, 2.0), Vec3.X, Vec3.Y)).orThrow()
        val part = Booleans.union(plate, boss, fit).orThrow()
        val extras = List(unrelatedCount) { i ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", Frame(Vec3(20.0 + 2.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        }
        val stock = Body(part.faces + extras.flatMap { it.faces })
        val checksBefore = CheckWork.boundaryReads
        val moved = assertNotNull(WidenedBoss.moved(stock, FaceName("boss.side0"), 0.5, fit))
        val checks = CheckWork.boundaryReads - checksBefore
        val expected = 10.0 * 10.0 * 2.0 + PI * 2.5 * 2.5 * 3.0 + unrelatedCount
        assertEquals(expected, MassProperties.of(moved).volume, 1e-3)
        return checks
    }

    @Test
    fun chamferChainMoveScalesIdenticallyAcrossTenAndOneThousandUnrelatedBoxes() {
        val small = chamferChainWork(10)
        val large = chamferChainWork(1_000)
        assertEquals(small, large, "ChamferChains boundary checks must not grow with unrelated solids")
    }

    private fun chamferChainWork(unrelatedCount: Int): Long {
        val box = Solids.box(Vec3(10.0, 10.0, 6.0), "box").orThrow()
        val upright = box.edges.single { it.midpoint == Vec3(10.0, 0.0, 3.0) }
        val rounded = Blends.fillet(box, listOf(upright), 2.0, "fillet", fit).orThrow()
        val topRim = rounded.edges.first { it.midpoint.z == 6.0 && it.midpoint.y == 0.0 }
        val chamfered = Blends.chamfer(rounded, listOf(topRim), 0.5, "ch", fit, chain = true).orThrow()
        val chamferFace = chamfered.faces.first { it.name.value.startsWith("ch") }.name
        val extras = List(unrelatedCount) { i ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", Frame(Vec3(20.0 + 2.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        }
        val stock = Body(chamfered.faces + extras.flatMap { it.faces })
        val checksBefore = CheckWork.boundaryReads
        val moved = assertNotNull(ChamferChains.moved(stock, chamferFace, -0.2, fit)).orThrow()
        val checks = CheckWork.boundaryReads - checksBefore
        assertEquals(true, MassProperties.of(moved).volume < MassProperties.of(stock).volume)
        return checks
    }
}
