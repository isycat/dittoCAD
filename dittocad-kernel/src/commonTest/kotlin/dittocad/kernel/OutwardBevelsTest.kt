package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.OutwardBevels
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class OutwardBevelsTest {
    private val t = 0.5
    private val fit = Tolerance.DEFAULT
    private val shaft = 10.0
    private val bore = 6.0

    private fun ring(slope: Double, height: Double, sweep: Double = 2 * PI): Body {
        val width = slope * height
        val section = listOf(
            Vec2(bore, 0.0),
            Vec2(shaft, 0.0),
            Vec2(shaft, 8.0 - height),
            Vec2(shaft - width, 8.0),
            Vec2(bore + width, 8.0),
            Vec2(bore, 8.0 - height),
        )
        val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(Profile.polygon(section), side, axis, sweep, "ring").orThrow()
    }

    private fun top(part: Body) = part.faces.single { it.surface is Plane && it.bounds.min.z > 7.5 }

    private fun bevel(part: Body, outside: Boolean) = part.faces.single { it.surface is Cone && it.forward == outside }

    // A normal offset t translates the sloping line radially by t times the length of its unscaled normal.
    private fun volume(outside: Boolean, slope: Double, height: Double, lift: Double): Double {
        val r = if (outside) shaft else bore
        val sign = if (outside) 1.0 else -1.0
        val step = sign * t
        val lip = r - sign * slope * height
        val shift = step * sqrt(1 + slope * slope)
        val tip = lip + shift - sign * slope * lift
        val span = height + lift
        val cylinder = minOf(span, abs(shift - step) / slope)
        fun frustum(a: Double, b: Double, h: Double) = PI * h * (a * a + a * b + b * b) / 3
        val before = frustum(r, lip, height) + PI * lip * lip * lift
        val after = PI * (r + step) * (r + step) * cylinder + frustum(r + step, tip, span - cylinder)
        return abs(after - before)
    }

    @Test
    fun bothBevelsMeetTheRaisedOrHeldEndAtTheirNormalOffset() {
        for (slope in listOf(0.5, 1.0, 2.0)) {
            val part = ring(slope, 0.5)
            val end = top(part)
            for (outside in listOf(true, false)) {
                val face = bevel(part, outside)
                val raised = OutwardBevels(emptySet(), fit, part::facesOn)
                val held = OutwardBevels(setOf(end.name), fit, part::facesOn)
                val closed = assertNotNull(raised.tool(face, t) { false })
                val opened = assertNotNull(held.tool(face, t) { it === end })
                assertNear(volume(outside, slope, 0.5, t), checkedProperties(closed).volume)
                assertNear(volume(outside, slope, 0.5, 0.0), checkedProperties(opened).volume)
            }
        }
    }

    @Test
    fun aHeldEndCanCutAwayTheEntireOffsetCone() {
        val part = ring(1.0, 0.2)
        val held = OutwardBevels(setOf(top(part).name), fit, part::facesOn)
        for (outside in listOf(true, false)) {
            val tool = assertNotNull(held.tool(bevel(part, outside), t) { true })
            assertNear(volume(outside, 1.0, 0.2, 0.0), checkedProperties(tool).volume)
            assertEquals(1, tool.faces.count { it.surface is Cone })
            assertNear(top(part).bounds.max.z, tool.bounds.max.z)
        }
    }

    @Test
    fun aSteppedOpeningOrPartialTurnCannotUseAFullRing() {
        val part = ring(1.0, 0.5)
        val held = OutwardBevels(setOf(top(part).name), fit, part::facesOn)
        assertNull(held.tool(bevel(part, true), t) { false })
        val half = ring(1.0, 0.5, PI)
        val partial = OutwardBevels(emptySet(), fit, half::facesOn)
        assertNull(partial.tool(bevel(half, true), t) { true })
    }

    @Test
    fun onlyTheTwoRimsNeedNeighboursAmongOtherSolids() {
        val part = ring(1.0, 0.5)
        val face = bevel(part, true)
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "box$it").faces }
            val body = Body(part.faces + boxes)
            var seen = 0
            val bevels = OutwardBevels(emptySet(), fit) { edge ->
                seen++
                body.facesOn(edge)
            }
            val tool = assertNotNull(bevels.tool(face, t) { false })
            assertNear(volume(true, 1.0, 0.5, t), checkedProperties(tool).volume)
            seen
        }
        assertEquals(listOf(2, 2), counts)
    }
}
