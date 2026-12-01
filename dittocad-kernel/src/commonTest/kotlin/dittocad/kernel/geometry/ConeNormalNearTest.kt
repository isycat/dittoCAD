package dittocad.kernel.geometry

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A cone's gradient told from the point alone, as a trace asks it at every point it finds: the very normal its
 * parameters give, to the last bit, inside the cone and out, on either side of its apex and on its axis.
 */
class ConeNormalNearTest {
    @Test
    fun aConesNormalNearIsTheNormalItsParametersGive() {
        val cones = listOf(
            Cone(Frame.fromZ(Vec3(0.3, -1.2, 4.0), Vec3(0.2, 1.0, -0.4).normalized()), 7.5, 0.35),
            Cone(Frame.fromZ(Vec3(0.0, 0.0, -50.0), Vec3.Y), 50.0, 1e-6),
            Cone(Frame.fromZ(Vec3(-2.0, 5.0, 1.0), Vec3(-1.0, 0.0, 1.0).normalized()), 3.0, -1.7),
        )
        val into = DoubleArray(3)
        for (cone in cones) {
            for (i in 0 until POINTS) {
                val p = Vec3(SPREAD * sin(i * 0.37), SPREAD * cos(i * 1.13), SPREAD * sin(i * 2.71 + 0.5))
                val expected = cone.normal(cone.parameters(p))
                assertEquals(expected, cone.normalNear(p), "$cone at $p")
                cone.gradientInto(p, into, 0)
                assertEquals(expected, Vec3(into[0], into[1], into[2]), "$cone into at $p")
            }
            val onAxis = cone.frame.origin + cone.frame.z * 2.0
            assertEquals(cone.normal(cone.parameters(onAxis)), cone.normalNear(onAxis), "$cone on its axis")
        }
    }

    private companion object {
        const val POINTS = 500
        const val SPREAD = 60.0
    }
}
