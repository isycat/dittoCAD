package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import kotlin.test.Test
import kotlin.test.assertEquals

/** A body's faces are drawn in their own colours where it has them, the rest in the body's (304). */
class FaceColoursTest {
    @Test
    fun aFaceWithAColourOfItsOwnIsDrawnInIt() {
        val box = Solids.box(Vec3(1.0, 2.0, 3.0), "box", Frame.WORLD).orThrow()
        val (grey, teal) = Rgb(202, 209, 238) to Rgb(0, 128, 128)
        val coloured = box.faces.first()
        val body = SceneBody("box", box, Tessellator().mesh(box).orThrow(), grey, mapOf(coloured.name to teal))
        assertEquals(box.faces.map { if (it === coloured) teal else grey }, box.faces.map(body::colorOf))
    }
}
