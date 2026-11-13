package dittocad.kernel

import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.mesh.Tessellator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A body an edit made anew is meshed as if from nothing, but a face the edit left as it was keeps its mesh: the same
 * points, made once. Pressing a cylinder's top meshes the top and the round wall it stretches, never the bottom.
 */
class KeptFaceMeshesTest {
    private val tessellator = Tessellator(0.01)

    @Test
    fun aFaceAnEditLeftAsItWasKeepsItsMeshAndTheRestAreMeshedAnew() {
        val round = Solids.cylinder(5.0, 10.0, "c", Frame.WORLD).orThrow()
        val before = tessellator.mesh(round).orThrow()
        val top = round.faces.maxBy { it.bounds.center.z }.name
        val bottom = round.faces.minBy { it.bounds.center.z }.name
        val pressed = Shells.moveFace(round, top, 2.0).orThrow()
        val kept = tessellator.mesh(pressed, before).orThrow()
        val fresh = tessellator.mesh(pressed).orThrow()
        assertEquals(fresh.faces.map { it.face.name }, kept.faces.map { it.face.name })
        fresh.faces.zip(kept.faces).forEach { (a, b) ->
            assertEquals(a.positions, b.positions, "${a.face.name} is meshed as from nothing")
            assertTrue(a.triangles.contentEquals(b.triangles), "${a.face.name}'s triangles")
            assertSame(pressed.faces.single { it.name == b.face.name }, b.face, "the new body's own face")
        }
        val keptBottom = kept.faces.single { it.face.name == bottom }.positions
        assertSame(before.faces.single { it.face.name == bottom }.positions, keptBottom, "kept, not made again")
        val madeTop = kept.faces.single { it.face.name == top }.positions
        assertTrue(madeTop !== before.faces.single { it.face.name == top }.positions, "the moved top is made again")
    }
}
