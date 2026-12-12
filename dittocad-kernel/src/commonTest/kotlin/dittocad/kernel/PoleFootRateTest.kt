package dittocad.kernel

import dittocad.kernel.check.footRate
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SAMPLES = 20_000

/**
 * A bicubic patch whose last row of its net is one point, as a file closes a blend's corner, with knots along v spread
 * as a file's are: the volume sum asks how fast an edge's foot runs on it where a loose edge passes by the point. On the
 * side that closes to the point the derivatives cross to rounding alone: there the parameters have no rate, and a step
 * from beside it onto that side takes the normal the surface comes to. The RC buggy's crankcase could not be measured:
 * its foot's rate took a rounding-level cross for a normal and then met an exact zero.
 */
class PoleFootRateTest {
    private val apex = Vec3(-12.7866, -9.0831, 18.9198)
    private val knotsV = listOf(
        0.0, 0.0, 0.0, 0.0, 0.10340796131271, 0.206815922625421, 0.206815922625421, 0.307258501532436, 0.407701080439451,
        0.407701080439451, 0.520023305611422, 0.632345530783392, 0.632345530783392, 0.719079836202535, 0.805814141621678,
        0.805814141621678, 0.902907070810839, 1.0, 1.0, 1.0, 1.0,
    )
    private val columns = knotsV.size - 4
    private val patch = BSplineSurface(
        3,
        3,
        List(4) { 0.0 } + List(4) { 1.0 },
        knotsV,
        (0 until 4).map { i ->
            (0 until columns).map { j ->
                val left = 3 - i
                if (left == 0) apex else apex + Vec3(-0.3 * left + 0.05 * j, -0.2 * j * left / 3.0, -0.1 * left + 0.02 * j * j / columns)
            }
        },
    )
    private val passing = apex + Vec3(1e-7, 2e-7, -1e-7)
    private val rate = Vec3(-0.17, -0.95, -0.25)

    private fun along(u: Double) = (0..SAMPLES).map { k -> runCatching { patch.footRate(Vec2(u, k.toDouble() / SAMPLES), passing, rate) } }

    @Test
    fun onTheSideClosedToAPointTheFootHasNoRate() {
        val asked = along(1.0)
        assertEquals(emptyList(), asked.mapNotNull { it.exceptionOrNull()?.message }.distinct(), "no foot's rate fails")
        assertEquals(0, asked.count { it.getOrNull() != null }, "the parameters have no rate where the net is one point")
    }

    @Test
    fun besideTheSideClosedToAPointTheFootRunsAtARate() {
        listOf(1.0 - 1e-6, 1.0 - 1e-9).forEach { u ->
            val asked = along(u)
            assertEquals(emptyList(), asked.mapNotNull { it.exceptionOrNull()?.message }.distinct(), "no foot's rate fails at u $u")
            assertTrue(
                asked.all { result -> result.getOrNull()?.let { it.x.isFinite() && it.y.isFinite() } ?: true },
                "every rate at u $u is a number",
            )
        }
    }
}
