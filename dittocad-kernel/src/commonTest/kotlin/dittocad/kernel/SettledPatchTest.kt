package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.tracedBranches
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertTrue

class SettledPatchTest {
    @Test
    fun patchesOnFourSidesOfTheMinimumKeepOnePointOnEitherSurfaceOrder() {
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val squares = listOf(1.0, -1.0, 1.0)
        val net = squares.mapIndexed { i, x ->
            squares.mapIndexed { j, y -> Vec3(i - 1.0, j - 1.0, x + y) }
        }
        val floor = Plane(Frame.WORLD)
        val bowl = BSplineSurface(2, 2, knots, knots, net)
        val region = Aabb(Vec3(-1.0, -1.0, -1.0), Vec3(1.0, 1.0, 2.0))
        for ((first, second) in listOf(floor to bowl, bowl to floor)) {
            val result = tracedBranches(first, second, region, past = 0.0)
            assertTrue(result.curves.isEmpty())
            assertTrue(result.crossings.single().length <= Tolerance.DEFAULT.linear)
        }
    }
}
