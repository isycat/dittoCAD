package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Border
import dittocad.kernel.geometry.widened
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertNull

/**
 * A fitted fillet whose net closes to a point at one end of its rail, as a file closes a blend's corner, widened past
 * a border that runs into that point: at the point the surface has no slope across the border, so no way on round the
 * ball's arc, and it is not widened there (null) rather than stopping on a direction of nothing. The RC buggy's fuel
 * tank stopped so on "a zero vector has no direction" as a face beside such a fillet was dragged.
 */
class WidenedBesidePoleTest {
    private val apex = Vec3(-12.7866, -9.0831, 18.9198)
    private val columns = 5
    private val patch = BSplineSurface(
        3,
        3,
        List(4) { 0.0 } + List(4) { 1.0 },
        listOf(0.0, 0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0, 1.0),
        (0 until 4).map { i ->
            (0 until columns).map { j ->
                val left = 3 - i
                if (left == 0) apex else apex + Vec3(-0.3 * left + 0.05 * j, -0.2 * j * left / 3.0, -0.1 * left + 0.02 * j * j / columns)
            }
        },
    )

    @Test
    fun aBorderRunningIntoThePointIsNotWidened() {
        listOf(true, false).forEach { atEnd ->
            assertNull(patch.widened(Border(alongU = false, atEnd = atEnd), 0.5, 1.0, 0.1), "at end $atEnd")
        }
    }
}
