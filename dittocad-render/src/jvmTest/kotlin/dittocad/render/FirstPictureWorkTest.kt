package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.Smoothing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDTH = 640
private const val HEIGHT = 400
private const val BODIES = 58

/**
 * The most uploads the first picture of a model takes, however many bodies it has: a batch's faces (vertices and
 * indices), its lines and the culling's buffers, the face states and the slots, and the frame's own few.
 */
private const val FIRST_PICTURE_UPLOADS = 24

/**
 * What the GPU is given to build for the first picture of a model, counted, never timed: a fixed few uploads however
 * many bodies it has, never one a body; and no pipeline or shader module compiled again for a model opened after
 * another, or for an edit, where each batch's shaders used to compile their pipelines anew (seven a batch).
 */
class FirstPictureWorkTest {
    private fun body(index: Int, height: Double = 40.0): SceneBody {
        val at = Frame(Vec3((index % 8) * 70.0, (index / 8) * 50.0, 0.0), Vec3.X, Vec3.Y)
        val solid = Solids.cylinder(12.0, height, "part $index", at).orThrow()
        return SceneBody("body $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(205, 209, 238))
    }

    private val bodies = (0 until BODIES).map { body(it) }
    private val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
    private val look = Look(List(bodies.sumOf { it.mesh.faces.size } + 1) { null }, Rgb(14, 15, 18), 1.0)

    private fun frame(scene: Scene) =
        ModelFrame(scene, emptyList(), look, Framing(camera, WIDTH, HEIGHT), Backdrop(BACKGROUND, null), emptyList())

    @Test
    fun aModelsFirstPictureUploadsAFewBuffersAndCompilesNothingTwice() {
        // A first model, so every shader the view draws with has been made once in this JVM.
        val first = OffscreenView()
        first.drawOnly(frame(Scene(bodies)))

        val before = first.gpuWork
        val second = OffscreenView()
        second.drawOnly(frame(Scene(bodies)))
        val opened = second.gpuWork - before
        println("the first picture of another model of $BODIES bodies: $opened")
        assertEquals(0, opened.pipelines, "opening another model compiles no pipeline")
        assertEquals(0, opened.shaderModules, "opening another model compiles no shader module")
        assertTrue(opened.uploads <= FIRST_PICTURE_UPLOADS, "the first picture took ${opened.uploads} uploads, over $FIRST_PICTURE_UPLOADS")

        val beforeEdit = second.gpuWork
        second.drawOnly(frame(Scene(listOf(body(0, height = 55.0)) + bodies.drop(1))))
        val edited = second.gpuWork - beforeEdit
        println("an edit of one body: $edited")
        assertEquals(0, edited.pipelines, "an edit, a batch of its own, compiles no pipeline")
        assertEquals(0, edited.shaderModules, "an edit compiles no shader module")
        assertTrue(edited.uploads <= FIRST_PICTURE_UPLOADS, "an edit took ${edited.uploads} uploads, over $FIRST_PICTURE_UPLOADS")
    }

    @Test
    fun aViewWarmedUpCompilesNothingForItsFirstPicture() {
        OffscreenView().warmUp()
        val before = OffscreenView().gpuWork
        val view = OffscreenView()
        view.drawOnly(frame(Scene(bodies)))
        val first = view.gpuWork - before
        println("the first picture after warming up: $first")
        assertEquals(0, first.pipelines, "a first picture after the warm-up compiles no pipeline")
        assertEquals(0, first.shaderModules, "a first picture after the warm-up compiles no shader module")
    }

    /** The warm-up draws mirror images too: the first picture of a model with some compiles nothing either. */
    @Test
    fun aViewWarmedUpCompilesNothingForItsFirstMirrorImage() {
        OffscreenView().warmUp()
        val before = OffscreenView().gpuWork
        val view = OffscreenView()
        val mirror = Transform.reflection(Vec3(-50.0, 0.0, 0.0), Vec3(1.0, 0.0, 0.0))
        val images = bodies.take(BODIES / 2).map { SceneBody("${it.id} image", it.body, it.mesh, it.color, placement = mirror) }
        view.drawOnly(
            frame(Scene(bodies + images)).let {
                ModelFrame(it.scene, it.sheets, lookOf(it.scene), it.framing, it.backdrop, it.hidden)
            },
        )
        val first = view.gpuWork - before
        println("the first picture of mirror images after warming up: $first")
        assertEquals(0, first.pipelines, "a first mirror image after the warm-up compiles no pipeline")
        assertEquals(0, first.shaderModules, "a first mirror image after the warm-up compiles no shader module")
    }

    private fun lookOf(scene: Scene) = Look(List(scene.faceCount + 1) { null }, Rgb(14, 15, 18), 1.0)

    /**
     * The window's surface is warmed in the smoothing the view draws in alone: that leaves a first picture in it
     * nothing to compile, and compiles nothing of the smoothings nobody chose on the way to the first file's picture.
     */
    @Test
    fun aViewWarmedInItsOwnSmoothingCompilesNothingForItsFirstPicture() {
        Smoothing.entries.forEach { smoothing ->
            assertEquals(setOf(smoothing), warmUpFramesFor(smoothing).map { it.smoothing }.toSet(), "the warm-up for $smoothing")
        }
        val warm = OffscreenView()
        warmUpFramesFor(Smoothing.FAST).forEach(warm::drawOnly)
        val before = warm.gpuWork
        val view = OffscreenView()
        val fast = frame(Scene(bodies)).let {
            ModelFrame(it.scene, it.sheets, it.look, it.framing, it.backdrop, it.hidden, Smoothing.FAST)
        }
        view.drawOnly(fast)
        val first = view.gpuWork - before
        assertEquals(0, first.pipelines, "a first picture after its own smoothing's warm-up compiles a pipeline")
        assertEquals(0, first.shaderModules, "a first picture after its own smoothing's warm-up compiles a shader module")
    }
}
