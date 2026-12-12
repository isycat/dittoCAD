package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.meetingThrough
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A blend's cap can end where the face it ends on touches the blend's face rather than crosses it: the cap is followed
 * from its steep end and must end at that point itself, where the corner's vertex lies, not a step short of it or past
 * it. A cylinder in a torus's hole, touching the tube's inner equator, meets it in two branches crossing there.
 */
class CapToTouchingEndTest {
    private val torus = Torus(Frame.WORLD, MAJOR, MINOR)
    private val cylinder = Cylinder(Frame(Vec3(MAJOR - MINOR - RADIUS, 0.0, 0.0), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 0.0, 1.0)), RADIUS)
    private val touch = Vec3(MAJOR - MINOR, 0.0, 0.0)

    @Test
    fun aCapFollowedToWhereTheSurfacesTouchEndsThere() {
        // Where both meet at height HIGH, on the tube's inner side.
        val x = MAJOR - MINOR - RADIUS + sqrt(RADIUS * RADIUS - HIGH * HIGH)
        val fromAxis = MAJOR - sqrt(MINOR * MINOR - HIGH * HIGH)
        val steep = Vec3(x, sqrt(fromAxis * fromAxis - x * x), HIGH)
        assertTrue(sine(steep) > STEEP && sine(touch) < FLUSH, "one end crosses steeply, the other is a touch")
        val ends = listOf(steep, touch)
        val found = assertIs<SurfaceIntersection.Curves>(meetingThrough(torus, cylinder, Tolerance.DEFAULT, box(REACH + 1.0), ends))
        val one = found.curves.single()
        ends.forEach { end -> assertTrue(one.point(one.parameter(end)).distanceTo(end) <= ON, "it passes $end") }
    }

    private fun sine(p: Vec3): Double = (unit(torus, p) cross unit(cylinder, p)).length

    private fun unit(surface: Surface, p: Vec3): Vec3 = surface.gradient(p).normalized()

    private fun box(reach: Double) = Aabb(Vec3(-reach, -reach, -reach), Vec3(reach, reach, reach))

    private companion object {
        const val MAJOR = 5.0
        const val MINOR = 1.0
        const val RADIUS = 3.0
        const val REACH = 7.0
        const val HIGH = 0.5
        const val STEEP = 0.3
        const val FLUSH = 1e-9
        const val ON = 1e-9
    }
}
