package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.FADED_OPACITY
import dittocad.viewport.FaceKey
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.MarkLayer
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rasterizer
import dittocad.viewport.RenderedFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The parts out of an edit's context are drawn as one see-through layer, slightly darkened: a faded part never shows
 * through another in front of it, and what is in context shows through both at the layer's opacity.
 */
class FadedLayerPictureTest {
    private val camera = Camera(Vec3(0.0, 0.0, 0.0), DISTANCE, YAW, PITCH)

    /** A cube of side [size] centred on [centre]. */
    private fun cube(name: String, centre: Vec3, size: Double, colour: Rgb): SceneBody {
        val half = size / 2
        val solid = Solids.box(Vec3(size, size, size), name, Frame(centre - Vec3(half, half, half), Vec3.X, Vec3.Y)).orThrow()
        return SceneBody(name, solid, Tessellator(0.02).mesh(solid).orThrow(), colour)
    }

    // Along the line of sight: the near faded cube, a faded one behind it and to the right, and the one in context
    // farther behind and to the left.
    private val near = cube("near", camera.facing * NEAR_AT, NEAR_SIZE, GREY)
    private val far = cube("far", camera.facing * FAR_AT + camera.right * ASIDE, FAR_SIZE, GREY)
    private val inContext = cube("in context", camera.facing * IN_CONTEXT_AT - camera.right * ASIDE, IN_CONTEXT_SIZE, RED)
    private val fadedBodies = setOf(near.id, far.id)

    private fun marksOf(scene: Scene): List<Mark?> = List(scene.faceCount + 1) { id ->
        scene.keyOf(id)?.takeIf { it.body in fadedBodies }?.let { FADED }
    }

    private fun frameOf(scene: Scene) = ModelFrame(
        scene,
        emptyList(),
        Look(marksOf(scene), EDGES, 1.5),
        Framing(camera, WIDTH, HEIGHT),
        Backdrop(BACKGROUND, null),
        emptyList(),
    )

    private fun drawn(name: String, vararg bodies: SceneBody): Pixels =
        ReadbackImage().pictureOf(frameOf(Scene(bodies.toList()))).pixels().also { writeImage("faded-$name", it) }

    private val whole = Scene(listOf(near, far, inContext))
    private val reference: RenderedFrame = Rasterizer().render(whole, camera, WIDTH, HEIGHT, marksOf(whole))
    private val nearFaces = near.mesh.faces.map { whole.idOf(FaceKey(near.id, it.face)) }.toSet()
    private val inContextFaces = inContext.mesh.faces.map { whole.idOf(FaceKey(inContext.id, it.face)) }.toSet()

    /** Where [of] says the same at every pixel [INSET] or fewer pixels from ([x], [y]): away from where it changes. */
    private fun inside(x: Int, y: Int, of: (Int, Int) -> Int): Boolean =
        x in INSET until WIDTH - INSET && y in INSET until HEIGHT - INSET &&
            (-INSET..INSET).all { dy -> (-INSET..INSET).all { dx -> of(x + dx, y + dy) == of(x, y) } }

    private fun layerAt(x: Int, y: Int): Int = reference.faded?.let { layer ->
        val index = y * WIDTH + x
        if (layer.showsAt(index)) layer.ids[index] else 0
    } ?: 0

    /** The pixels well inside a face of the near cube, its nearest surface there, with the model's [model] under it. */
    private fun nearOver(model: (Int) -> Boolean): List<Pair<Int, Int>> =
        (0 until HEIGHT).flatMap { y -> (0 until WIDTH).map { x -> x to y } }.filter { (x, y) ->
            layerAt(x, y) in nearFaces && model(reference.idAt(x, y)) && inside(x, y, ::layerAt) &&
                inside(x, y) { px, py -> reference.idAt(px, py) }
        }

    private fun Pixels.channels(at: Pair<Int, Int>): List<Int> {
        val argb = this[at.first, at.second]
        return listOf(argb shr 16 and 0xff, argb shr 8 and 0xff, argb and 0xff)
    }

    @Test
    fun aFadedPartNeverShowsThroughAnotherInFrontOfIt() {
        val farAlone = Rasterizer().render(Scene(listOf(far)), camera, WIDTH, HEIGHT)
        val overFar = nearOver { it == 0 }.filter { (x, y) -> inside(x, y) { px, py -> farAlone.idAt(px, py) } && farAlone.idAt(x, y) != 0 }
        assertTrue(overFar.size > ENOUGH, "the near cube lies over the far one at ${overFar.size} pixels")
        val both = drawn("both", near, far, inContext)
        val nearOnly = drawn("near-only", near, inContext)
        val differ = overFar.filter { at -> both.channels(at).zip(nearOnly.channels(at)).any { (a, b) -> abs(a - b) > SAME } }
        assertEquals(emptyList(), differ.take(SHOWN), "the far faded cube shows through the near one at ${differ.size} pixels")
    }

    @Test
    fun whatIsInContextShowsThroughTheFadedLayerAtItsOpacity() {
        val overInContext = nearOver { it in inContextFaces }
        assertTrue(overInContext.size > ENOUGH, "the near cube lies over the one in context at ${overInContext.size} pixels")
        val both = drawn("all", near, far, inContext)
        val without = drawn("without-in-context", near, far)
        val alone = drawn("in-context-alone", inContext)
        val wrong = overInContext.filter { at ->
            val (with, bare, own) = Triple(both.channels(at), without.channels(at), alone.channels(at))
            val background = listOf(BACKGROUND.red, BACKGROUND.green, BACKGROUND.blue)
            // Over the background or over the part in context, the layer hides the same share of what is behind it.
            (0..2).any { c -> abs((with[c] - bare[c]) - ((1 - FADED_OPACITY) * (own[c] - background[c])).roundToInt()) > BLENDED }
        }
        assertEquals(emptyList(), wrong.take(SHOWN), "the part in context does not show through at ${wrong.size} pixels")
        // And it does show: the red part lifts the red of the faded cube in front of it.
        assertTrue(overInContext.all { both.channels(it)[0] > without.channels(it)[0] + SHOWS }, "the part in context shows")
    }

    @Test
    fun theFadedLayerIsDrawnOnlyWhileAFaceIsInIt() {
        val view = OffscreenView()
        val scene = Scene(listOf(near, far, inContext))
        val plain =
            ModelFrame(
                scene,
                emptyList(),
                Look(
                    List(scene.faceCount + 1) {
                        null
                    },
                    EDGES,
                    1.5,
                ),
                Framing(camera, WIDTH, HEIGHT),
                Backdrop(BACKGROUND, null),
                emptyList(),
            )
        view.drawOnly(plain)
        val draws = view.bodyDraws
        val shaders = view.bodyShaders
        view.drawOnly(frameOf(scene))
        assertTrue(view.bodyDraws > draws, "a face in the faded layer draws the layer: ${view.bodyDraws} draws")
        assertEquals(shaders, view.bodyShaders, "with shaders made with the batch")
        val uploads = view.uploads
        view.drawOnly(plain)
        assertEquals(draws, view.bodyDraws, "with none in it, the layer is not drawn")
        assertEquals(uploads, view.uploads, "fading a part and back uploads no mesh")
    }

    private companion object {
        const val WIDTH = 320
        const val HEIGHT = 240
        const val DISTANCE = 220.0
        const val YAW = 0.6
        const val PITCH = 0.35
        const val NEAR_AT = 40.0
        const val NEAR_SIZE = 40.0
        const val FAR_AT = 0.0
        const val FAR_SIZE = 40.0
        const val IN_CONTEXT_AT = -50.0
        const val IN_CONTEXT_SIZE = 50.0
        const val ASIDE = 22.0
        const val INSET = 3

        // Enough pixels for the comparison to say something.
        const val ENOUGH = 150

        // How many levels two draws of the same pixel may differ by, and a blend by, for the shaders' rounding.
        const val SAME = 1
        const val BLENDED = 3

        // How much the red part lifts the red of the faded cube in front of it, at the least.
        const val SHOWS = 20
        const val SHOWN = 5
        val GREY = Rgb(150, 160, 175)
        val RED = Rgb(230, 60, 60)
        val EDGES = Rgb(14, 15, 18)
        val FADED = Mark(BACKGROUND, 0.2, layer = MarkLayer.FADED)
    }
}
