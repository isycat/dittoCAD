package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.MeasureWork
import dittocad.kernel.construct.DraftBoolean
import dittocad.kernel.construct.DraftShapes
import dittocad.kernel.construct.DraftShapesWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DraftVolumeAndShapesWorkTest {
    private val fit = Tolerance.DEFAULT
    private val angle = 5.0 * PI / 180.0

    private fun draftWork(count: Int, offsetY: Double): Triple<Double, Long, Long> {
        // Each count starts with nothing kept of what was measured lately so earlier tests in the same thread cannot skew it.
        forgetLately()
        val block = Solids.box(Vec3(10.0, 10.0, 10.0), "block", Frame(Vec3(0.0, offsetY, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val side = block.faces.single { face ->
            val p = face.surface as? Plane
            p != null && p.frame.z.x > 0.9 && face.forward
        }
        val far = List(count) { i ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", Frame(Vec3(30.0 + 2.0 * i, offsetY, 0.0), Vec3.X, Vec3.Y)).orThrow()
        }
        val stock = Body(block.faces + far.flatMap { it.faces })
        val neutral = Frame(Vec3(0.0, offsetY, 0.0), Vec3.X, Vec3.Y)

        val beforePoints = MeasureWork.points
        val beforeScans = DraftShapesWork.bodySurfaceScans
        val drafted = assertNotNull(DraftBoolean.draftedOrNull(stock, side.name, angle, neutral, fit))
        val checked = DraftShapes(stock, setOf(side.name), angle, neutral, fit).checked(drafted)
        val measurePoints = MeasureWork.points - beforePoints
        val bodyScans = DraftShapesWork.bodySurfaceScans - beforeScans

        assertTrue(BodyCheck.wholeSince(checked, listOf(stock), fit))
        val taken = MassProperties.taken(stock, checked, block.bounds)
        return Triple(taken, measurePoints, bodyScans)
    }

    @Test
    fun draftBooleanAndDraftShapesWorkStaysConstantAcrossUnrelatedBoxes() {
        val (taken10, points10, scans10) = draftWork(10, offsetY = 0.0)
        val (taken1000, points1000, scans1000) = draftWork(1_000, offsetY = 50.0)
        assertEquals(taken10, taken1000, fit.linear)
        assertTrue(points10 > 0)
        assertEquals(points10, points1000)
        assertEquals(0L, scans10)
        assertEquals(0L, scans1000)
    }

    @Test
    fun draftBooleanProducesExactDraftedVolumeChange() {
        val block = Solids.box(Vec3(10.0, 10.0, 10.0), "block").orThrow()
        val side = block.faces.single { face ->
            val p = face.surface as? Plane
            p != null && p.frame.z.x > 0.9 && face.forward
        }
        val neutral = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)
        val drafted = assertNotNull(DraftBoolean.draftedOrNull(block, FaceName(side.name.value), angle, neutral, fit))
        val checked = DraftShapes(block, setOf(side.name), angle, neutral, fit).checked(drafted)
        val expected = 0.5 * 10.0 * (10.0 * kotlin.math.tan(angle)) * 10.0
        val actual = kotlin.math.abs(MassProperties.taken(block, checked, block.bounds))
        assertEquals(expected, actual, 1e-3)
    }
}
