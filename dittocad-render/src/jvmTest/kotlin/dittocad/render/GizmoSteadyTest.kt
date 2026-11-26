package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Gizmo
import dittocad.viewport.GizmoPart
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertTrue

private const val WIDTH = 480
private const val HEIGHT = 360

/**
 * The move handle drawn as the view turns: each of its parts shows its own colour wherever it is, from frame to frame,
 * never another part of it, or its own fill, showing through by turns (owner, 2026-11-25: it flickers when the camera
 * moves). A square's edge strip is all edge, at every angle.
 */
class GizmoSteadyTest {
    private val plate = Solids.box(Vec3(120.0, 120.0, 10.0), "plate").orThrow()
    private val scene = Scene(listOf(SceneBody("plate", plate, Tessellator(0.01).mesh(plate).orThrow(), Rgb(190, 186, 230))))
    private val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)
    private val origin = Vec3(60.0, 60.0, 10.0)
    private val scale = 70.0
    private val blue = Rgb(60, 120, 255)

    // A square on the plate's top, as the move handle's XY square, its edge strip wide enough to sample.
    private val from = 0.2
    private val to = 0.45
    private val edge = 0.05
    private val gizmo = Gizmo(
        origin,
        scale,
        listOf(
            GizmoPart.Arrow(Vec3.X, 0.1, 1.0, 0.03, 0.2, 0.08, Rgb(230, 70, 70), 1f),
            GizmoPart.Arrow(Vec3.Y, 0.1, 1.0, 0.03, 0.2, 0.08, Rgb(70, 200, 90), 1f),
            GizmoPart.Arrow(Vec3.Z, 0.1, 1.0, 0.03, 0.2, 0.08, blue, 1f),
            GizmoPart.Square(
                listOf(Vec3(from, from, 0.0), Vec3(to, from, 0.0), Vec3(to, to, 0.0), Vec3(from, to, 0.0)),
                edge,
                blue,
                0.3f,
            ),
            GizmoPart.Cube(listOf(Vec3.X, Vec3.Y, Vec3.Z), 0.05, Rgb(230, 230, 230), 1f),
        ),
    )

    private fun drawn(view: ReadbackImage, camera: Camera): IntArray {
        val frame =
            ModelFrame(scene, emptyList(), look, Framing(camera, WIDTH, HEIGHT), Backdrop(BACKGROUND, null), emptyList(), gizmo = gizmo)
        val bytes = checkNotNull(Bitmap.makeFromImage(view.imageOf(frame)).readPixels())
        return IntArray(WIDTH * HEIGHT) { i ->
            (bytes[4 * i + 2].toInt() and 0xff shl 16) or (bytes[4 * i + 1].toInt() and 0xff shl 8) or (bytes[4 * i].toInt() and 0xff)
        }
    }

    /** How blue a pixel is over its red: the edge, nearly solid, is far bluer than the fill over the plate. */
    private fun blueness(rgb: Int) = (rgb and 0xff) - (rgb shr 16 and 0xff)

    @Test
    fun aSquaresEdgeIsAllEdgeAtEveryAngle() {
        val view = ReadbackImage()
        val start = Camera.framing(plate.bounds)
        val mid = edge / 2
        // Points along the middle of the edge strip, clear of its corners.
        val strip = (1..7).flatMap { k ->
            val t = from + (to - from) * k / 8.0
            listOf(Vec3(t, from + mid, 0.0), Vec3(t, to - mid, 0.0), Vec3(from + mid, t, 0.0), Vec3(to - mid, t, 0.0))
        }.map { origin + it * scale }
        val inside = listOf(Vec3((from + to) / 2, (from + to) / 2, 0.0)).map { origin + it * scale }
        val worst = (0 until 24).map { step ->
            val camera = start.orbited(step * 0.13, step * 0.011)
            val pixels = drawn(view, camera)
            fun at(p: Vec3) = camera.project(p, WIDTH, HEIGHT)?.pixel?.let { pixels[it.y.toInt() * WIDTH + it.x.toInt()] }
            val edges = strip.mapNotNull(::at).map(::blueness)
            val fill = inside.mapNotNull(::at).map(::blueness).single()
            println("step $step edge min ${edges.min()} max ${edges.max()} fill $fill")
            edges.min() - fill
        }
        // A pixel the strip's smoothed border crosses is partly fill: still far bluer than the fill, which shows about none.
        assertTrue(worst.all { it > 30 }, "the edge strip shows as edge, never as fill: $worst")
    }

    @Test
    fun eachArrowShowsItsOwnColourAlongItsShaftAtEveryAngle() {
        val view = ReadbackImage()
        val start = Camera.framing(plate.bounds)
        val shafts = listOf(
            Vec3.X to { rgb: Int -> (rgb shr 16 and 0xff) - (rgb and 0xff) },
            Vec3.Y to { rgb: Int -> (rgb shr 8 and 0xff) - (rgb shr 16 and 0xff) },
        )
        val worst = (0 until 24).map { step ->
            val camera = start.orbited(step * 0.13, step * 0.011)
            val pixels = drawn(view, camera)
            fun at(p: Vec3) = camera.project(p, WIDTH, HEIGHT)?.pixel?.let { pixels[it.y.toInt() * WIDTH + it.x.toInt()] }
            shafts.minOf { (axis, own) -> (3..7).mapNotNull { at(origin + axis * (scale * it / 10.0)) }.minOf(own) }
        }
        assertTrue(worst.all { it > 40 }, "each shaft shows its own colour: $worst")
    }
}
