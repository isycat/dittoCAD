package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Reflections: every body a test checks is also checked reflected (see `assertReflectsExactly`); here, what that does
 * not reach, and a reflected body built on further as its original is.
 */
class MirrorTest {
    private val slanted = Transform.reflection(Vec3(3.0, -2.0, 5.0), Vec3(1.0, 2.0, 2.0))

    @Test
    fun aReflectionFixesItsPlaneTurnsItsNormalRoundAndUndoesItself() {
        val mirror = Transform.reflection(Vec3(1.0, 2.0, 3.0), Vec3(0.0, 3.0, 4.0))
        assertTrue(mirror.reflects)
        assertFalse(Transform.rotation(Vec3.Z, 1.0, Vec3(1.0, 1.0, 0.0)).reflects)
        assertNear(Vec3(6.0, 6.0, 0.0), mirror.point(Vec3(6.0, 6.0, 0.0)), what = "a point of the plane")
        assertNear(Vec3(1.0, -1.0, -1.0), mirror.point(Vec3(1.0, 5.0, 7.0)), what = "a point five along the normal")
        val p = Vec3(-4.0, 7.5, 2.25)
        assertNear(p, (mirror after mirror).point(p), what = "reflected twice")
    }

    @Test
    fun aReflectedTorusOrPipeKeepsAFacesParametersInOneRunWhereverItsSeamWas() {
        val torus = Torus(Frame.WORLD, 10.0, 2.0, seam = 0.3)
        val pipe = Pipe(Circle(Frame.WORLD, 10.0), 2.0, Plane(Frame(Vec3(0.0, 0.0, -2.0), Vec3.X, Vec3.Y)), seam = 0.3)
        listOf(torus, pipe).forEach { surface ->
            val image = surface.transformed(slanted)
            // Both lie just inside the seam's two sides; reflected, v runs the other way, from one to the other.
            val (first, last) = listOf(0.4, 6.5).map { v -> image.parameters(slanted.point(surface.point(Vec2(1.0, v)))).y }
            assertNear(-(6.5 - 0.4), last - first, what = "${surface::class.simpleName}: v across the face")
        }
    }

    private fun topEdges(body: Body) = (0..3).flatMap { Blends.edgesBetween(body, FaceName("box.top"), FaceName("box.side$it")) }

    @Test
    fun aReflectedBodyIsBlendedAndJoinedAsItsOriginalIs() {
        val block = box(40.0, 30.0, 20.0)
        val filleted = Blends.fillet(block, topEdges(block), 3.0, "f").orThrow()
        val volume = checkedProperties(filleted).volume
        val image = block.transformed(slanted)
        assertNear(volume, checkedProperties(Blends.fillet(image, topEdges(image), 3.0, "f").orThrow()).volume, what = "the image filleted")
        // Across its own side at x = 40, the image meets the original along that side's whole face.
        val acrossSide = Transform.reflection(Vec3(40.0, 0.0, 0.0), Vec3.X)
        val pair = Booleans.union(filleted, filleted.transformed(acrossSide)).orThrow()
        assertNear(2 * volume, checkedProperties(pair).volume, what = "the filleted block and its image joined")
    }
}
