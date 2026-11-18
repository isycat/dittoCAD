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

/** How many dark pixels the faint lines may lighten where they cross the dark ones. */
private const val CROSSINGS = 8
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

    // A light part, its edges dark on every face of it as lit (report 617 draws them light where dark ones would not show).
    private val scene = Scene(listOf(SceneBody("rounded", rounded, Tessellator(0.01).mesh(rounded).orThrow(), Rgb(215, 220, 230))))
    private val camera = Camera.framing(rounded.bounds)

    private fun dark(tangentEdges: TangentEdges): Int {
        val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.5, tangentEdges = tangentEdges)
        val frame = ModelFrame(scene, emptyList(), look, Framing(camera, WIDTH, HEIGHT), Backdrop(Rgb(215, 220, 230), null), emptyList())
        val bytes = checkNotNull(Bitmap.makeFromImage(ReadbackImage().imageOf(frame)).readPixels())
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
        // Where a faint line crosses a dark one at a corner it lightens a pixel or two of it.
        assertTrue(
            faint in hidden - CROSSINGS until visible,
            "faint, they are too light to count as dark: $faint between $hidden and $visible",
        )
    }
}
