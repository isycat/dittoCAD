package dittocad.render

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.measureTime

/** The owner's Wabeco support, as the viewport sees it: 58 bodies. */
private const val BODIES = 58

/** A 4K screen, as the owner's. */
private const val WIDTH = 3840
private const val HEIGHT = 2160

/**
 * The longest a 4K frame of a model of Wabeco's size may take on the readback display, drawn and read back into the
 * frame's pixels: ten times the 12 ms the machine this was written on measures, so a slower machine passes and a
 * return of per-frame meshing or sorting, which takes seconds, does not.
 */
private val FRAME_BUDGET = 120.milliseconds

/**
 * The GPU view on a model of Wabeco's size: 58 bodies with curved faces, over 360,000 triangles. Turning the view or
 * lighting a face draws again without uploading a mesh; changing one body uploads that body's alone.
 */
class WabecoScaleTest {
    private fun part(index: Int): SceneBody {
        val (x, y) = (index % 8) * 70.0 to (index / 8) * 50.0
        val plate = Solids.box(Vec3(60.0, 40.0, 20.0), "plate $index", Frame(Vec3(x, y, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val drilled = Booleans.subtract(
            plate,
            Solids.cylinder(12.0, 40.0, "bore $index", Frame(Vec3(x + 30.0, y + 20.0, -10.0), Vec3.X, Vec3.Y)).orThrow(),
        ).orThrow()
        return SceneBody("body $index", drilled, Tessellator(0.000025).mesh(drilled).orThrow(), Rgb(205, 209, 238))
    }

    private val bodies = (0 until BODIES).map(::part)
    private val scene = Scene(bodies)
    private val triangles = bodies.sumOf { body -> body.mesh.faces.sumOf { it.triangles.size / 3 } }
    private val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
    private val plain = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.5)

    private fun frame(scene: Scene, camera: Camera, look: Look) =
        ModelFrame(scene, emptyList(), look, Framing(camera, WIDTH, HEIGHT), Backdrop(BACKGROUND, null), emptyList())

    private fun median(times: List<Duration>) = times.sorted()[times.size / 2]

    @Test
    fun turningLightingAndChangingOneBodyUploadOnlyWhatChanged() {
        assertTrue(triangles > 300_000, "the model has only $triangles triangles")
        val view = ReadbackImage()
        view.imageOf(frame(scene, camera, plain))
        assertEquals(BODIES, view.uploads, "the first frame uploads each body once")

        val turns = (1..9).map { step ->
            measureTime { view.imageOf(frame(scene, camera.orbited(0.01 * step, 0.0), plain)) }
        }
        assertEquals(BODIES, view.uploads, "turning the view uploads nothing")

        val lit = Look(List(scene.faces.size + 1) { if (it == 5) Mark(Rgb(80, 140, 230), 0.4) else null }, Rgb(14, 15, 18), 1.5)
        val lighting = measureTime { view.imageOf(frame(scene, camera, lit)) }
        assertEquals(BODIES, view.uploads, "lighting a face uploads nothing")

        val changed = Scene(listOf(part(BODIES)) + bodies.drop(1))
        val changing = measureTime { view.imageOf(frame(changed, camera, plain)) }
        assertEquals(BODIES + 1, view.uploads, "changing one body uploads that body alone")

        val again = view.frames
        view.imageOf(frame(changed, camera, plain))
        assertEquals(again, view.frames, "the same frame asked again is not drawn again")

        // What the readback display adds to the GPU's own drawing, and what showing the frame on a canvas costs.
        val drawing = (1..5).map { step -> measureTime { view.imageOf(frame(changed, camera.orbited(-0.01 * step, 0.0), plain)) } }
        val image = view.imageOf(frame(changed, camera, plain))
        val canvas = Surface.makeRaster(ImageInfo(WIDTH, HEIGHT, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        val showing = (1..5).map { measureTime { canvas.canvas.drawImage(image, 0f, 0f) } }
        val gpu = OffscreenView().apply { drawOnly(frame(changed, camera, plain)) }
        val gpuOnly = (1..5).map { step -> measureTime { gpu.drawOnly(frame(changed, camera.orbited(0.02 * step, 0.0), plain)) } }
        println(
            "GPU view, $BODIES bodies, $triangles triangles, ${WIDTH}x$HEIGHT: turn ${median(turns)} (median of ${turns.size}), " +
                "light a face $lighting, change one body $changing, frames again ${median(drawing)}, " +
                "of which the GPU without readback ${median(gpuOnly)}, frame drawn on a CPU canvas ${median(showing)}",
        )
        assertTrue(median(turns) < FRAME_BUDGET, "a turn takes ${median(turns)}, over $FRAME_BUDGET")
        assertTrue(lighting < FRAME_BUDGET, "lighting a face takes $lighting, over $FRAME_BUDGET")
    }
}
