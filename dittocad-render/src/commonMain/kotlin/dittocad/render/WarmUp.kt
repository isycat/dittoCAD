package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.GridLine
import dittocad.viewport.GridLines
import dittocad.viewport.HiddenLayer
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.MarkLayer
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.Smoothing

/** The size the warm-up frames are drawn at: small, as only what they make ready matters. */
private const val WARM_SIZE = 64

/**
 * The warm-up model: a box whose first face is seen through, whose second is in a hidden layer, and whose third is faded,
 * and its mirror image, drawn from the same mesh under a placement that reflects, whose first face is seen through and
 * whose third is faded.
 */
private const val BOX = 10.0
private val WARM_COLOUR = Rgb(205, 209, 238)
private val WARM_EDGES = Rgb(14, 15, 18)
private val WARM_BACKGROUND = Rgb(30, 32, 36)
private const val HIDDEN_ARGB = 0xff4c8dff.toInt()
private const val GRID_ARGB = 0x60ffffff
private const val SEEN_THROUGH = 0.5
private const val FADED_FACE = 3
private const val LAYER_BEHIND = 0.08f
private const val LAYER_STRIPE = 0.3f
private const val LAYER_GAP = 7f
private const val LAYER_WIDTH = 2f

/**
 * Frames that draw with every shader and pass a view has, once in each smoothing, for a view to draw before it is
 * shown anything: a box with a face seen through (drawn alone), one in a hidden layer (the seen-faces pass) and one in
 * the faded layer, its lines culled, and its mirror image likewise, drawn by the shaders of what is drawn reflected,
 * over a grid. Drawn while nothing of the view is seen, they leave its pipelines compiled, its native calls
 * linked and its code compiled, so a model's first picture and first turns wait for none of it. The last is the
 * smoothing a view starts with, emptied.
 */
fun warmUpFrames(last: Smoothing = Smoothing.FAST): List<ModelFrame> {
    val box = Solids.box(Vec3(BOX, BOX, BOX), "warm-up box").orThrow()
    val mesh = Tessellator(0.01).mesh(box).orThrow()
    val mirror = Transform.reflection(box.bounds.min, Vec3(1.0, 0.0, 0.0))
    val scene = Scene(
        listOf(
            SceneBody("warm-up", box, mesh, WARM_COLOUR),
            SceneBody("warm-up image", box, mesh, WARM_COLOUR, placement = mirror),
        ),
    )
    val faces = scene.faces
    val boxFaces = mesh.faces.size
    val look = Look(
        List(faces.size + 1) { id ->
            when (id) {
                1, boxFaces + 1 -> Mark(WARM_COLOUR, 0.0, SEEN_THROUGH)
                FADED_FACE, boxFaces + FADED_FACE -> Mark(WARM_COLOUR, 0.0, layer = MarkLayer.FADED)
                else -> null
            }
        },
        WARM_EDGES,
        1.0,
    )
    val hidden = listOf(HiddenLayer(listOf(faces[1]), HIDDEN_ARGB, LAYER_BEHIND, LAYER_STRIPE, LAYER_GAP, LAYER_WIDTH))
    val grid = GridLines(listOf(GridLine(Vec3(-BOX, 0.0, 0.0), Vec3(BOX, 0.0, 0.0), GRID_ARGB)), Vec3.ZERO, BOX, 1f)
    val both = box.bounds.let { (min, max) -> Aabb.of(listOf(min, max, mirror.point(min), mirror.point(max))) }
    val framing = Framing(Camera.framing(both), WARM_SIZE, WARM_SIZE)
    val frames = (Smoothing.entries - last + last).map { smoothing ->
        ModelFrame(scene, emptyList(), look, framing, Backdrop(WARM_BACKGROUND, grid), hidden, smoothing)
    }
    return frames + frames.last().emptied()
}

/**
 * The warm-up frames ([warmUpFrames]) of [smoothing] alone, the one the view draws in: all a model's first picture and
 * first turns need, without the pipelines of the smoothings nobody chose, which compiled (multisampling's seven) on
 * the way to the first file's first picture. A smoothing chosen later compiles its own, once.
 */
fun warmUpFramesFor(smoothing: Smoothing): List<ModelFrame> = warmUpFrames(smoothing).filter { it.smoothing == smoothing }
