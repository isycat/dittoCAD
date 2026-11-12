package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A solid cone whose face holds its apex, cut by boxes: a box's face through the apex, square to the axis or holding it,
 * cuts the cone in lines that meet there, and what is cut away of the cone's face keeps the apex or leaves it.
 */
class ConeApexBooleanTest {
    /** A cone with its apex [apex] up the z axis, widening downwards to [BOTTOM], as wide as it is deep. */
    private fun cone(apex: Double): Body {
        val path = listOf(Segment.LineTo(Vec2(0.0, BOTTOM)), Segment.LineTo(Vec2(apex - BOTTOM, BOTTOM)), Segment.LineTo(Vec2(0.0, apex)))
        val frame = Frame(Vec3.ZERO, Vec3(-1.0, -1.0, 0.0).normalized(), Vec3.Z)
        return Solids.revolve(Profile(ProfileLoop.Path(Vec2(0.0, apex), path)), frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), TWO_PI, "k")
            .orThrow()
    }

    /** What [share] of a turn of the cone with apex [apex] holds between heights [low] and [high]: its radius is `apex − z`. */
    private fun coneBetween(apex: Double, low: Double, high: Double, share: Double): Double {
        val top = minOf(apex, high)
        val cube = { z: Double -> (apex - z) * (apex - z) * (apex - z) / 3 }
        return PI * share * (cube(low) - cube(top))
    }

    /** Boxes with an edge on the cone's axis, at its apex or below it: what is left is the box less a quarter of the cone. */
    @Test
    fun aBoxWithAnEdgeOnTheAxisCutsAQuarterOfTheConeWhetherOrNotItHoldsTheApex() {
        listOf(0.0, 1.0).forEach { apex ->
            listOf(4.0, 8.0).forEach { size ->
                listOf(-1.0, -3.0).forEach { floor ->
                    val left = Booleans.subtract(box(size, size, size, at = Vec3(0.0, 0.0, floor)), cone(apex)).orThrow()
                    val want = size * size * size - coneBetween(apex, floor, floor + size, 0.25)
                    assertNear(want, checkedProperties(left).volume, 1e-12, "apex $apex, box $size from $floor")
                }
            }
        }
    }

    /** A box's face that holds the axis cuts the cone's face in two lines through its apex, which lies within the box's face. */
    @Test
    fun aBoxFaceHoldingTheAxisCutsTheConeInTwoLinesThroughItsApex() {
        val left = Booleans.subtract(box(4.0, 8.0, 4.0, at = Vec3(0.0, -4.0, -1.0)), cone(0.0)).orThrow()
        assertNear(128.0 - coneBetween(0.0, -1.0, 3.0, 0.5), checkedProperties(left).volume, 1e-12, "half the cone")
        val off = Booleans.intersect(box(4.0, 4.0, 4.0, at = Vec3(0.5, 0.5, -1.0)), cone(0.0)).orThrow()
        assertTrue(checkedProperties(off).volume > 0.0, "a box off the axis holds some of the cone")
    }

    private companion object {
        const val BOTTOM = -6.0
    }
}
