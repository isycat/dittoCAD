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
import dittocad.viewport.Smoothing
import org.jetbrains.skia.Bitmap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

private const val WIDTH = 240
private const val HEIGHT = 180

/** How far a pixel's channel may be off the finer picture's, and how many pixels a picture may have that far off. */
private const val STEP = 50
private const val MOST_STRAY = 3

/** How far apart a grey pixel's channels are at most. */
private const val NOT_GREY = 12
private val CHANNELS = 0..2
private const val BITS = 8

/** How many times larger each way the reference picture is drawn, then averaged down to the view's pixels. */
private const val FINER = 4

/**
 * The move handle's own look, whatever the view's smoothing: its edges as smooth as a picture drawn four times finer and
 * averaged down, and its centre cube solid from every side and every distance, never showing its far faces or what
 * lies inside it.
 */
class GizmoPictureTest {
    private val plate = Solids.box(Vec3(400.0, 400.0, 10.0), "plate").orThrow()
    private val scene = Scene(listOf(SceneBody("plate", plate, Tessellator(0.01).mesh(plate).orThrow(), Rgb(190, 186, 230))))
    private val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)
    private val origin = Vec3(200.0, 200.0, 10.0)

    /** No model at all: only the handle has edges to smooth. */
    private val empty = Scene(emptyList())
    private val grey = Rgb(230, 230, 230)

    /** The handle as the app makes it, its shafts reaching into the cube so a cube drawn inside out shows them. */
    private fun gizmo(scale: Double) = Gizmo(
        origin,
        scale,
        listOf(
            GizmoPart.Arrow(Vec3.X, 0.0, 1.0, 0.03, 0.2, 0.08, Rgb(230, 70, 70), 1f),
            GizmoPart.Arrow(Vec3.Y, 0.0, 1.0, 0.03, 0.2, 0.08, Rgb(70, 200, 90), 1f),
            GizmoPart.Arrow(Vec3.Z, 0.0, 1.0, 0.03, 0.2, 0.08, Rgb(60, 120, 255), 1f),
            GizmoPart.Square(
                listOf(Vec3(0.2, 0.2, 0.0), Vec3(0.45, 0.2, 0.0), Vec3(0.45, 0.45, 0.0), Vec3(0.2, 0.45, 0.0)),
                0.03,
                Rgb(60, 120, 255),
                0.3f,
            ),
            GizmoPart.Cube(listOf(Vec3.X, Vec3.Y, Vec3.Z), 0.12, grey, 1f),
        ),
    )

    private fun drawn(view: ReadbackImage, camera: Camera, width: Int, height: Int, smoothing: Smoothing, shown: Scene = scene): IntArray {
        val frame = ModelFrame(
            shown,
            emptyList(),
            look,
            Framing(camera, width, height),
            Backdrop(BACKGROUND, null),
            emptyList(),
            smoothing = smoothing,
            gizmo = gizmo(camera.distance * 0.3),
        )
        val bytes = checkNotNull(Bitmap.makeFromImage(view.imageOf(frame)).readPixels())
        return IntArray(width * height) { i ->
            (bytes[4 * i + 2].toInt() and 0xff shl 16) or (bytes[4 * i + 1].toInt() and 0xff shl 8) or (bytes[4 * i].toInt() and 0xff)
        }
    }

    private fun channel(rgb: Int, index: Int) = rgb shr index * BITS and 0xff

    private fun apart(a: Int, b: Int) = CHANNELS.maxOf { abs(channel(a, it) - channel(b, it)) }

    private fun greyness(rgb: Int) = CHANNELS.maxOf { channel(rgb, it) } - CHANNELS.minOf { channel(rgb, it) }

    /** The colour of the view's pixel [x], [y] as the [FINER] picture [fine] has it: its samples' average. */
    private fun averaged(fine: IntArray, x: Int, y: Int): Int {
        val samples = (0 until FINER * FINER).map { k -> fine[(y * FINER + k / FINER) * WIDTH * FINER + x * FINER + k % FINER] }
        return CHANNELS.sumOf { c -> samples.sumOf { channel(it, c) } / samples.size shl c * BITS }
    }

    private fun cameras(): List<Camera> {
        val start = Camera.framing(plate.bounds).copy(target = origin)
        return (0 until 8).map { step -> start.orbited(0.4 + step * 0.7, 0.25 + step * 0.05) }
    }

    @Test
    fun theHandlesEdgesAreSmoothAtEverySmoothing() {
        val view = ReadbackImage()
        val stray = cameras().take(4).flatMap { camera ->
            val fine = drawn(view, camera, WIDTH * FINER, HEIGHT * FINER, Smoothing.OFF, empty)
            val average = IntArray(WIDTH * HEIGHT) { i -> averaged(fine, i % WIDTH, i / WIDTH) }
            Smoothing.entries.map { smoothing ->
                val coarse = drawn(view, camera, WIDTH, HEIGHT, smoothing, empty)
                // Pixels more than a fifth of the way off the finer picture's average: a stair step on an edge.
                smoothing to coarse.indices.count { i -> apart(coarse[i], average[i]) > STEP }
            }
        }
        assertTrue(stray.all { it.second <= MOST_STRAY }, "the handle's edges match a picture four times finer: $stray")
    }

    @Test
    fun theCubeIsSolidFromEverySideAndDistance() {
        val view = ReadbackImage()
        // Seen from where every arrow points away from the eye, so the cube's near faces hide each shaft's start.
        val away = (0 until 6).map { step -> Camera(origin, 900.0, PI + 0.3 + step * 0.18, -0.25 - step * 0.1) }
        val stray = away.flatMap { camera -> listOf(camera, camera.copy(distance = 9000.0), camera.copy(distance = 90000.0)) }
            .flatMap { camera ->
                val pixels = drawn(view, camera, WIDTH, HEIGHT, Smoothing.OFF)
                val centre = checkNotNull(camera.project(origin, WIDTH, HEIGHT)).pixel
                // A square well within the cube's outline round its centre: only the cube's near faces show there.
                (-3..3).flatMap { dy -> (-3..3).map { dx -> pixels[(centre.y.toInt() + dy) * WIDTH + centre.x.toInt() + dx] } }
                    .filter { greyness(it) > NOT_GREY }
                    .map { camera.distance to Integer.toHexString(it) }
            }
        assertTrue(stray.isEmpty(), "the cube's middle shows only its grey near faces: ${stray.take(10)}")
    }
}
