package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rasterizer
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.Smoothing
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDTH = 480
private const val HEIGHT = 320

/** How far from where the reference changes face a pixel must be to count as inside a face: past any smoothing's reach. */
private const val INSIDE = 3

/**
 * The picture's smoothing: with none, every pixel is one of the few colours the faces, the edges and the background
 * have; each way of smoothing leaves the pixels well inside a face or the background exactly as they are and puts
 * colours between along the edges.
 */
class SmoothingTest {
    private val box = Solids.box(Vec3(60.0, 40.0, 20.0), "box").orThrow()
    private val scene = Scene(listOf(SceneBody("box", box, Tessellator(0.01).mesh(box).orThrow(), Rgb(205, 109, 138))))
    private val camera = Camera.framing(box.bounds)
    private val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)
    private val reference = Rasterizer().render(scene, camera, WIDTH, HEIGHT)

    private fun drawn(smoothing: Smoothing): IntArray {
        val frame = ModelFrame(scene, emptyList(), look, Framing(camera, WIDTH, HEIGHT), Backdrop(BACKGROUND, null), emptyList(), smoothing)
        val bytes = checkNotNull(Bitmap.makeFromImage(ReadbackImage().imageOf(frame)).readPixels())
        return IntArray(WIDTH * HEIGHT) { i ->
            (bytes[4 * i + 2].toInt() and 0xff shl 16) or (bytes[4 * i + 1].toInt() and 0xff shl 8) or (bytes[4 * i].toInt() and 0xff)
        }
    }

    /** The pixels well inside one face, or inside the background, as the reference rasterizer has them. */
    private val inside: List<Int> = (INSIDE until HEIGHT - INSIDE).flatMap { y -> (INSIDE until WIDTH - INSIDE).map { x -> x to y } }
        .filter { (x, y) ->
            (-INSIDE..INSIDE).all { dy ->
                (-INSIDE..INSIDE).all { dx ->
                    reference.idAt(x + dx, y + dy) ==
                        reference.idAt(x, y)
                }
            }
        }
        .map { (x, y) -> y * WIDTH + x }

    @Test
    fun smoothingSoftensTheEdgesAndLeavesTheFacesAsTheyAre() {
        val plain = drawn(Smoothing.OFF)
        val colours = plain.toSet().size
        // Three faces seen, the edges and the background.
        assertTrue(colours <= 8, "unsmoothed, the picture has $colours colours")
        Smoothing.entries.filter { it != Smoothing.OFF }.forEach { smoothing ->
            val smooth = drawn(smoothing)
            assertEquals(
                0,
                inside.count {
                    smooth[it] != plain[it]
                },
                "$smoothing: pixels well inside a face or the background that changed",
            )
            val between = smooth.toSet().size
            assertTrue(
                between > colours * 2,
                "$smoothing: the picture has $between colours, edges softened, where unsmoothed it has $colours",
            )
        }
    }
}
