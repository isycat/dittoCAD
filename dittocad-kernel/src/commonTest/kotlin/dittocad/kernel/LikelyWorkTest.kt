package dittocad.kernel

import dittocad.kernel.boolean.likelyWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals

/** The work intersecting two placed bodies is likely to ask, read from the pairs of their faces whose boxes meet. */
class LikelyWorkTest {
    private val cube = Solids.box(Vec3(10.0, 10.0, 10.0), "cube").orThrow()
    private val corner = Vec3(5.0, 5.0, 5.0)

    /**
     * Two cubes, one placed with a corner in the other: each far face of the first meets the two near faces of the
     * second across it, six pairs of planes, one piece each; placed clear, none.
     */
    @Test
    fun theFacePairsMetAreCountedWhereverTheBodiesAreDrawnOrPlaced() {
        assertEquals(6L, likelyWork(cube, Transform.IDENTITY, cube, Transform.translation(corner)))
        val drawnThere = Solids.box(Vec3(10.0, 10.0, 10.0), "there", Frame.WORLD.copy(origin = corner)).orThrow()
        assertEquals(6L, likelyWork(cube, Transform.IDENTITY, drawnThere, Transform.IDENTITY), "drawn where it was placed")
        assertEquals(6L, likelyWork(cube, Transform.translation(-corner), cube, Transform.IDENTITY), "the first placed instead")
        assertEquals(0L, likelyWork(cube, Transform.IDENTITY, cube, Transform.translation(Vec3(20.0, 0.0, 0.0))), "placed clear")
    }
}
