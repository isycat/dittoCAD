package dittocad.kernel

import dittocad.kernel.check.MeasureWork
import dittocad.kernel.check.boundedArea
import dittocad.kernel.check.sharingPatchPoints
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PatchPointTest {
    private val fit = Tolerance.DEFAULT
    private val name = FaceName("box.side0")

    private fun wall(): Face {
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val grid = listOf(Vec3.ZERO, Vec3.X * 6.0).map { point ->
            val start = point + Vec3.Y * fit.linear
            listOf(start, start + Vec3.Z * 4.0)
        }
        val sheet = BSplineSurface(1, 1, knots, knots, grid)
        val stock = Solids.box(Vec3(6.0, 5.0, 4.0), "box").orThrow()
        val side = assertNotNull(stock.faceCalled(name))
        return Face(sheet, true, side.loops, side.name)
    }

    private fun counted(count: Int): Pair<Long, Long> {
        val expected = wall()
        val before = MeasureWork.points
        val area = expected.boundedArea()
        val measured = expected.measure
        val full = MeasureWork.points - before
        val others = List(count) {
            Solids.box(Vec3(1.0, 1.0, 1.0), "other$it", Frame.WORLD.copy(origin = Vec3.X * (10.0 * (it + 1)))).orThrow()
        }
        val stock = Body(listOf(wall()) + others.flatMap { it.faces })
        val face = assertNotNull(stock.faceCalled(name))
        val shared = MeasureWork.sharedAcross
        val start = MeasureWork.points
        sharingPatchPoints {
            assertEquals(area, face.boundedArea())
            val afterArea = MeasureWork.points
            assertEquals(measured, face.measure)
            assertTrue(MeasureWork.points > afterArea)
        }
        val used = MeasureWork.points - start
        val kept = MeasureWork.sharedAcross - shared
        assertTrue(kept > 0L)
        assertTrue(used < full)
        return used to kept
    }

    @Test
    fun aTrimWithAGapSharesOnlyTheIntegralAcrossTheWall() {
        assertEquals(counted(10), counted(1_000))
    }

    @Test
    fun aSecondProofDoesNotKeepTheFirstProofsPoints() {
        val face = wall()
        sharingPatchPoints { face.boundedArea() }
        val before = MeasureWork.sharedAcross
        val volume = sharingPatchPoints { face.measure }
        assertEquals(before, MeasureWork.sharedAcross)
        assertEquals(wall().measure, volume)
    }
}
