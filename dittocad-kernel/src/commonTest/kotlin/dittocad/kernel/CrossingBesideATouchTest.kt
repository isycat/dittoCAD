package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A screw in a hole of its own size, tilted a few degrees about a point a micron short of the hole's mouth: the two
 * cylinders touch along a line there, and the circle at the mouth crosses the screw's cylinder a few tens of nanometres
 * from the point it starts at, which lies within the tolerance of the screw all the same. The crossing is where the
 * circle meets the screw, not its start.
 */
class CrossingBesideATouchTest {
    @Test
    fun aCircleCrossesWhereTheDistanceChangesSignNotAtAStartNearIt() {
        val tolerance = Tolerance.DEFAULT
        val tilt = 8.0 * PI / 180.0
        val screw = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3(0.0, sin(tilt), -cos(tilt))), RADIUS)
        val mouth = Circle(Frame(Vec3(0.0, SHORT, 0.0), Vec3.X, Vec3(0.0, 0.0, -1.0)), RADIUS)
        val start = mouth.point(PI)
        assertTrue(abs(screw.signedDistance(start)) <= tolerance.linear, "the mouth starts within the tolerance of the screw")
        val roots = curveSurfaceContact(mouth, PI, 3 * PI, screw, tolerance).parameters
        val beside = roots.filter { it > PI && mouth.point(it).distanceTo(start) in tolerance.linear * NEAR..SHORT }
        assertTrue(beside.size == 1, "one crossing beside the start, found $roots")
        assertTrue(abs(screw.signedDistance(mouth.point(beside.single()))) <= tolerance.linear * 1e-3, "it lies on the screw")
    }

    private companion object {
        const val RADIUS = 1.5
        const val SHORT = 1.06e-3
        const val NEAR = 10.0
    }
}
