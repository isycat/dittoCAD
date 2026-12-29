package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.GridLine
import dittocad.viewport.GridLines
import dittocad.viewport.GridShown
import dittocad.viewport.GroundCircle
import dittocad.viewport.GroundField
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Projection
import dittocad.viewport.Ray
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import org.jetbrains.skia.Bitmap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDTH = 480
private const val HEIGHT = 360

/** The box's size, standing on the ground at the world's origin. */
private val SIZE = Vec3(80.0, 40.0, 30.0)

/** How far apart the grid's lines are, and how far from the box's footprint they run. */
private const val STEP = 5.0
private const val AROUND = 200.0

/** How bright, in every channel, a pixel of a white grid line is taken to be: the box's purple is never this. */
private const val LIT = 200

/** How far from the box's outline, in pixels, a pixel is taken to be well inside it. */
private const val INSIDE = 3

/**
 * The grid lies on the world's ground, so where the ground is nearer the eye than the model it is drawn over the model
 * (owner, 2026-11-24: looking up from below, the grid was not over the model where it should be). Where the model is
 * nearer, the model hides it.
 */
class GridPictureTest {
    private val box = Solids.box(SIZE, "box").orThrow()
    private val scene = Scene(listOf(SceneBody("box", box, Tessellator(0.01).mesh(box).orThrow(), Rgb(118, 115, 198))))
    private val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)

    /** White lines every [STEP] over the ground round the box, all full wherever they are. */
    private val grid = GridLines(
        (-AROUND.toInt() / STEP.toInt()..(AROUND.toInt() + SIZE.x.toInt()) / STEP.toInt()).flatMap { k ->
            val at = k * STEP
            listOf(
                GridLine(Vec3(at, -AROUND, 0.0), Vec3(at, SIZE.y + AROUND, 0.0), -1),
                GridLine(Vec3(-AROUND, at, 0.0), Vec3(SIZE.x + AROUND, at, 0.0), -1),
            )
        },
        Vec3(SIZE.x / 2, SIZE.y / 2, 0.0),
        1e6,
        1f,
    )

    private fun drawn(camera: Camera, grid: GridLines = this.grid): IntArray {
        val frame = ModelFrame(scene, emptyList(), look, Framing(camera, WIDTH, HEIGHT), Backdrop(BACKGROUND, grid), emptyList())
        val bytes = checkNotNull(Bitmap.makeFromImage(ReadbackImage().pictureOf(frame)).readPixels())
        return IntArray(WIDTH * HEIGHT) { i ->
            (bytes[4 * i + 2].toInt() and 0xff shl 16) or (bytes[4 * i + 1].toInt() and 0xff shl 8) or (bytes[4 * i].toInt() and 0xff)
        }
    }

    private fun lit(rgb: Int) = minOf(rgb shr 16 and 0xff, rgb shr 8 and 0xff, rgb and 0xff) >= LIT

    /** How far along [ray] it enters the box, or null where it misses. */
    private fun intoBox(ray: Ray): Double? {
        var (near, far) = Double.NEGATIVE_INFINITY to Double.POSITIVE_INFINITY
        for (axis in 0..2) {
            fun of(v: Vec3) = when (axis) {
                0 -> v.x
                1 -> v.y
                else -> v.z
            }
            val (o, d, top) = Triple(of(ray.origin), of(ray.direction), of(SIZE))
            if (abs(d) < 1e-12) {
                if (o < 0 || o > top) return null
                continue
            }
            val (a, b) = -o / d to (top - o) / d
            near = max(near, min(a, b))
            far = min(far, max(a, b))
        }
        return near.takeIf { it <= far && it > 0 }
    }

    /** The pixels well inside the box's outline where [nearer] says of the ground, how far along their ray, and the box. */
    private fun pixelsWhere(camera: Camera, nearer: (Double, Double) -> Boolean): List<Int> =
        (0 until HEIGHT).flatMap { y -> (0 until WIDTH).map { x -> x to y } }.filter { (x, y) ->
            (-INSIDE..INSIDE).all { d ->
                listOf(x + d to y, x to y + d).all { (px, py) ->
                    val ray = camera.ray(px + 0.5, py + 0.5, WIDTH, HEIGHT)
                    val box = intoBox(ray)
                    val ground = (-ray.origin.z / ray.direction.z).takeIf { ray.direction.z != 0.0 && it > 0 }
                    box != null && ground != null && nearer(ground, box)
                }
            }
        }.map { (x, y) -> y * WIDTH + x }

    /** Looking up from below, the ground between the eye and the box's sides shows its lines over them. */
    @Test
    fun fromBelowTheGridIsDrawnOverTheModelBehindTheGround() {
        val camera = Camera(target = Vec3(40.0, 20.0, 15.0), distance = 250.0, yaw = 1.0, pitch = -0.5)
        assertTrue(camera.eye.z < 0, "the eye is below the ground")
        val rgb = drawn(camera)
        // Where the ground is well nearer than the box: off its bottom, which lies on the ground itself.
        val behind = pixelsWhere(camera) { ground, box -> ground < box * 0.98 }
        assertTrue(behind.size > 500, "the box's sides show behind the ground over ${behind.size} pixels")
        val lines = behind.count { lit(rgb[it]) }
        assertTrue(lines > behind.size / 10, "pixels of the grid's lines over the box behind the ground: $lines of ${behind.size}")
    }

    /** Looking down from above, the box hides the ground under it: no line is drawn over it. */
    @Test
    fun fromAboveTheModelHidesTheGridUnderIt() {
        val camera = Camera(target = Vec3(40.0, 20.0, 15.0), distance = 250.0, yaw = 1.0, pitch = 0.5)
        val rgb = drawn(camera)
        val over = pixelsWhere(camera) { ground, box -> box < ground }
        assertTrue(over.size > 500, "the box covers the ground over ${over.size} pixels")
        assertEquals(0, over.count { lit(rgb[it]) }, "pixels of the grid's lines drawn over the box in front of the ground")
    }

    /** Shown round a part, its lines end where the part's field does: straight down, only the picture's middle has any. */
    @Test
    fun inAFieldTheLinesEndWithIt() {
        val field = GroundField.of(GroundCircle(SIZE.x / 2, SIZE.y / 2, 10.0))
        val round = GridLines(grid.lines, grid.centre, grid.reach, grid.width, GridShown(field))
        val camera = Camera(target = Vec3(40.0, 20.0, 0.0), distance = 500.0, yaw = 0.0, pitch = 1.5, projection = Projection.ORTHOGRAPHIC)
        val rgb = drawn(camera, round)
        val brightest = { away: ClosedFloatingPointRange<Double> ->
            rgb.indices.filter { at ->
                val ray = camera.ray(at % WIDTH + 0.5, at / WIDTH + 0.5, WIDTH, HEIGHT)
                val ground = ray.origin + ray.direction * (-ray.origin.z / ray.direction.z)
                hypot(ground.x - 40.0, ground.y - 20.0) in away
            }.maxOf { rgb[it] and 0xff }
        }
        assertTrue(brightest(45.0..55.0) > 100, "lines well inside the field: ${brightest(45.0..55.0)}")
        assertTrue(brightest(84.0..120.0) <= BACKGROUND.blue + 1, "none beyond it: ${brightest(84.0..120.0)}")
    }

    /** In an orthographic view, the grid is not clipped at the model's depth bounds near the top or bottom of the view. */
    @Test
    fun orthographicGridReachesTopAndBottomOfView() {
        val camera = Camera(
            target = Vec3(40.0, 20.0, 15.0),
            distance = 400.0,
            yaw = 1.0,
            pitch = 0.5,
            projection = Projection.ORTHOGRAPHIC,
        )
        val rgb = drawn(camera)
        val topBand = (0 until HEIGHT / 6).flatMap { y -> (0 until WIDTH).map { x -> y * WIDTH + x } }
        val bottomBand = (HEIGHT * 5 / 6 until HEIGHT).flatMap { y -> (0 until WIDTH).map { x -> y * WIDTH + x } }
        assertTrue(topBand.any { lit(rgb[it]) }, "grid lines reach the top of an orthographic view")
        assertTrue(bottomBand.any { lit(rgb[it]) }, "grid lines reach the bottom of an orthographic view")
    }
}
