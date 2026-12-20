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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The reference Wabeco support, as the viewport sees it: 58 bodies. */
private const val BODIES = 58

/** A 4K screen, as the reference. */
private const val WIDTH = 3840
private const val HEIGHT = 2160

/**
 * The GPU view on a model of Wabeco's size: 58 bodies with curved faces, over 350,000 triangles. Turning the view or
 * lighting a face draws again without uploading a mesh; changing one body uploads that body's alone. The work is
 * counted, never timed: a return of per-frame meshing or slot writing shows in the counts on any machine.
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

    @Test
    fun turningLightingAndChangingOneBodyUploadOnlyWhatChanged() {
        assertTrue(triangles > 300_000, "the model has only $triangles triangles")
        val view = ReadbackImage()
        view.imageOf(frame(scene, camera, plain))
        assertEquals(BODIES, view.uploads, "the first frame uploads each body once")

        // The GPU's own work, counted: what it is given, what is written for it and how many draws the bodies take.
        val gpu = OffscreenView().apply { drawOnly(frame(scene, camera, plain)) }
        val draws = gpu.bodyDraws
        assertTrue(draws < BODIES, "the $BODIES bodies take $draws draws a frame: one a body or more")
        val first = Counted.of(gpu)

        repeat(TURNS) { step ->
            val turned = frame(scene, camera.orbited(0.01 * (step + 1), 0.0), plain)
            view.imageOf(turned)
            gpu.drawOnly(turned)
        }
        assertEquals(BODIES, view.uploads, "turning the view uploads nothing")
        assertEquals(first, Counted.of(gpu), "turning the view $TURNS times gives the GPU nothing new and writes nothing for it")
        assertEquals(draws, gpu.bodyDraws, "a turned view takes the draws it took")

        val lit = Look(List(scene.faces.size + 1) { if (it == 5) Mark(Rgb(80, 140, 230), 0.4) else null }, Rgb(14, 15, 18), 1.5)
        view.imageOf(frame(scene, camera, lit))
        gpu.drawOnly(frame(scene, camera, lit))
        assertEquals(BODIES, view.uploads, "lighting a face uploads nothing")
        assertEquals(
            first.copy(faceStateWrites = first.faceStateWrites + 1, stateUploads = first.stateUploads + 1),
            Counted.of(gpu),
            "lighting a face writes that face's state alone and gives the states to the GPU once",
        )

        val changed = Scene(listOf(part(BODIES)) + bodies.drop(1))
        view.imageOf(frame(changed, camera, plain))
        assertEquals(BODIES + 1, view.uploads, "changing one body uploads that body alone")

        val again = view.frames
        view.imageOf(frame(changed, camera, plain))
        assertEquals(again, view.frames, "the same frame asked again is not drawn again")
        println("GPU view, $BODIES bodies, $triangles triangles, ${WIDTH}x$HEIGHT: $draws draws a frame for the bodies")
    }

    /** What a view has given the GPU and written for it so far: meshes, slots, faces' states and their uploads. */
    private data class Counted(val uploads: Int, val slotWrites: Int, val faceStateWrites: Int, val stateUploads: Int) {
        companion object {
            fun of(view: OffscreenView) = Counted(view.uploads, view.slotWrites, view.faceStateWrites, view.stateUploads)
        }
    }
}

/** How many times the view is turned. */
private const val TURNS = 9
