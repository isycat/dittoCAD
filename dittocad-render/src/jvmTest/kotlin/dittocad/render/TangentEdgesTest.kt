package dittocad.render

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.FaceName
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.TangentEdges
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDTH = 640
private const val HEIGHT = 480

/** A pixel this much darker than the faces is a line's. */
private const val DARK = 60

private const val SIDES = 3
private const val ROUND = 3.0

/**
 * The edges between faces that meet smoothly, as a fillet's with the faces it rounds between, are drawn as the look says:
 * as any edge, which is how they are drawn unless the user chooses otherwise, fainter, or not at all; the edges where
 * faces meet at an angle are drawn the same whatever it says.
 */
class TangentEdgesTest {
    private val box = Solids.box(Vec3(60.0, 40.0, 20.0), "box").orThrow()

    // Its top's four edges rounded: each fillet meets the top and a side smoothly, along an edge each, in the view's sight.
    private val rounded = Blends.fillet(
        box,
        (0..SIDES).flatMap { Blends.edgesBetween(box, FaceName("box.top"), FaceName("box.side$it")) },
        ROUND,
        "fillet",
    ).orThrow()
    private val scene = Scene(listOf(SceneBody("rounded", rounded, Tessellator(0.01).mesh(rounded).orThrow(), Rgb(150, 160, 175))))
    private val camera = Camera.framing(rounded.bounds)

    private fun dark(tangentEdges: TangentEdges): Int {
        val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.5, tangentEdges = tangentEdges)
        val frame = ModelFrame(scene, emptyList(), look, Framing(camera, WIDTH, HEIGHT), Backdrop(Rgb(150, 160, 175), null), emptyList())
        val bytes = checkNotNull(Bitmap.makeFromImage(ReadbackImage().pictureOf(frame)).readPixels())
        return (0 until WIDTH * HEIGHT).count { (bytes[4 * it + 1].toInt() and 0xff) < DARK }
    }

    @Test
    fun tangentEdgesShowAsTheLookSays() {
        val visible = dark(TangentEdges.VISIBLE)
        val hidden = dark(TangentEdges.HIDDEN)
        assertEquals(visible, dark(Look(emptyList(), Rgb(0, 0, 0), 1.0).tangentEdges), "a look that says nothing draws them as any edge")
        assertTrue(hidden > 0, "hidden, the edges where faces meet at an angle are still drawn: $hidden dark pixels")
        assertTrue(hidden < visible * 0.9, "hidden, fewer pixels are a line's: $hidden of $visible")
        val faint = dark(TangentEdges.FAINT)
        assertTrue(faint in hidden until visible, "faint, they are too light to count as dark: $faint between $hidden and $visible")
    }
}
