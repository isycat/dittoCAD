package dittocad.kernel

import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test

/** A face with no edges, a whole ball as a file's bearing holds one, dragged is carried whole: its normal is read inside it. */
class BallShiftTest {
    @Test
    fun aWholeBallDraggedIsCarriedWhole() {
        val ball = Body(listOf(Face(Sphere(Frame.WORLD, RADIUS), true, emptyList(), FaceName("ball"))))
        val carried = Shells.shiftFace(ball, FaceName("ball"), Vec3.X * PULL).orThrow()
        assertNear(4.0 / 3.0 * PI * RADIUS * RADIUS * RADIUS, checkedProperties(carried).volume, what = "the ball's volume:")
        assertNear(PULL, carried.properties.centroid.x, what = "the ball's centre:")
    }

    private companion object {
        const val RADIUS = 5.0
        const val PULL = 2.0
    }
}
