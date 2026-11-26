package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Rgb
import dittocad.viewport.SceneBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * What the view is fitted round in depth is what it draws, each body's mesh by its box: never the body's exact surfaces,
 * which the frames' thread measured for every body new to a scene, half a second for a hover's frame on a large
 * assembly.
 */
class SphereRoundTest {
    @Test
    fun theSphereIsRoundTheMeshesDrawnNotTheBodiesSurfaces() {
        val here = Solids.box(Vec3(2.0, 2.0, 2.0), "here").orThrow()
        // Drawn by the mesh of a box elsewhere: the sphere is round that one.
        val there = Solids.box(Vec3(2.0, 2.0, 2.0), "there", Frame(Vec3(100.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val body = SceneBody("here", here, Tessellator().mesh(there).orThrow(), Rgb(202, 209, 238))
        val (centre, radius) = checkNotNull(sphereRound(listOfNotNull(body.mesh.box), emptyList()))
        assertEquals(101.0, centre.x, 1e-9)
        assertEquals(1.0, centre.y, 1e-9)
        assertEquals(Vec3(2.0, 2.0, 2.0).length / 2, radius, 1e-9)
        assertNull(sphereRound(emptyList(), emptyList()), "nothing drawn, nothing to be round")
    }
}
