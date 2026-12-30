package dittocad.kernel

import dittocad.kernel.blend.CarriedChamferContext
import dittocad.kernel.blend.ChamferAsk
import dittocad.kernel.blend.ChamferCurveSweep.WedgeRails
import dittocad.kernel.blend.RuledWedge
import dittocad.kernel.blend.Section
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CheckedRailsTest {
    private val fit = Tolerance.DEFAULT
    private val triangle = listOf(Vec3.ZERO, Vec3.X, Vec3.Y)

    private fun wedge(count: Int): RuledWedge {
        val block = box(4.0, 4.0, 4.0)
        val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3(8.0 + it * 2.0, 0.0, 0.0), "far$it").faces }
        val on = Body(block.faces + far)
        val edge = block.edges.first()
        val ask = ChamferAsk(on, listOf(edge), emptySet(), Section.Flat(0.5), "bevel", fit)
        return RuledWedge(CarriedChamferContext(ask, edge, on.facesOn(edge)))
    }

    private fun rails(low: Double, high: Double, read: () -> Unit): List<BSplineCurve> = hermitesThrough(
        triangle.map { origin ->
            val at = { t: Double ->
                read()
                origin + Vec3(t * t * t * t, 0.0, t)
            }
            val slope = { t: Double -> Vec3(4 * t * t * t, 0.0, 1.0) }
            at to slope
        },
        low,
        high,
        fit.linear,
    )

    private fun work(count: Int): Int {
        val ruled = wedge(count)
        var calls = 0
        val source = WedgeRails({ low, high -> rails(low, high) { calls++ } }, full = true)
        val checked = assertNotNull(source.checked(ruled, 0.0, 1.0))
        val first = calls
        val kept = assertNotNull(checked.along(0.0, 1.0))
        assertEquals(first, calls)
        assertTrue(checked.full)
        assertEquals(rails(0.0, 1.0) {}, kept)
        assertTrue(kept.all { it.points.size > it.degree + 1 })
        val made = assertNotNull(ruled.shape(0.0, 1.0, kept))
        assertTrue(BodyCheck.findings(made).isEmpty())
        assertNear(0.5, made.properties.volume)
        assertEquals(rails(0.0, 0.5) {}, checked.along(0.0, 0.5))
        assertEquals(rails(0.5, 1.0) {}, checked.along(0.5, 1.0))
        assertTrue(calls > first)
        assertEquals(kept, checked.along(0.0, 1.0))
        return calls
    }

    @Test
    fun theWedgeUsesTheRailsItsFoldCheckAlreadyFitted() {
        val small = work(10)
        assertTrue(small > 0)
        assertEquals(small, work(1_000))
    }

    @Test
    fun aRailRunningBackStillRejectsTheWedge() {
        val folded = triangle.map { origin ->
            val step = if (origin == Vec3.ZERO) -Vec3.Z else Vec3.Z
            BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(origin, origin + step))
        }
        val source = WedgeRails({ _, _ -> folded })
        assertNull(source.checked(wedge(10), 0.0, 1.0))
    }
}
