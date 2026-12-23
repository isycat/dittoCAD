package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.DraftOutline
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertNotNull

/**
 * A block with one upright corner cut out square, so its top is an L with one inward corner, and the top drafted to a
 * plane that crosses it: the plane lies under the top on one side of the crossing and over it on the other.
 */
class DraftOutlineTest {
    private val body = Booleans.subtract(
        box(SIZE, SIZE, HEIGHT),
        box(NOTCH, NOTCH, 2 * HEIGHT, Vec3(NOTCH, NOTCH, -HEIGHT / 2)),
        Tolerance.DEFAULT,
    ).orThrow()
    private val top = body.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }

    /**
     * The walls stand upright all round the top, so what is cut and filled stands over the L itself, inward corner and
     * all: its volume is the L's area times the plane's height over the L's middle.
     */
    @Test
    fun thePieceIsCutAndFilledOverTheWholeLAndNoFurther() {
        val flat = Plane(Frame.fromZ(Vec3(CROSSING, 0.0, HEIGHT), Vec3(-sin(ANGLE), 0.0, cos(ANGLE))))
        val drafted = assertNotNull(DraftOutline(body, top, Tolerance.DEFAULT).across(flat, true), "the L drafted across its top")
        val area = SIZE * SIZE - NOTCH * NOTCH
        val middle = (SIZE * SIZE * SIZE / 2 - NOTCH * NOTCH * (NOTCH + NOTCH / 2)) / area
        val added = area * (middle - CROSSING) * tan(ANGLE)
        assertNear(
            checkedProperties(body).volume + added,
            checkedProperties(drafted).volume,
            1e-9,
            "cut before the crossing, filled after:",
        )
    }

    private companion object {
        const val SIZE = 20.0
        const val NOTCH = 10.0
        const val HEIGHT = 10.0
        const val CROSSING = 4.0
        const val ANGLE = PI / 60
    }
}
