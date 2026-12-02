package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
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
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDTH = 400
private const val HEIGHT = 300

/** A coarse pin: few, long outlines down its wall. */
private const val RADIUS = 18.0
private const val CHORD = 2.0
private const val TILT = 0.5

/** How far the eye is from the outline it grazes. */
private const val DISTANCE = 300.0

/** The eye is moved across the plane of the triangle it grazes this many steps each way, each this far, in millimetres. */
private const val STEPS = 2000
private const val STEP = 0.0005

/** Pixels a line's soft edge may reach past the body's own outline as the screen has it. */
private const val MARGIN = 4

/**
 * A line is shown or not as a whole: whether each face it bounds turns to the eye is asked once for the line, never at
 * each of its ends apart. Asked at each end, an outline whose triangle the eye looked along showed at one end and was
 * put out of sight at the other (its normal is held to a few bits, so the two ends' answers can differ), and its strip
 * ran from the first end across the picture to where lines not shown are put (report 188: black lines across the Wabeco
 * lid at some angles). With the eye moved across the plane of a triangle of an outline, nothing is drawn outside the
 * body as the screen has it, culled or not.
 */
class LineEndsTest {
    // Tilted, so its normals and lines lie off the axes, where the few bits a normal is held to come only near them.
    private val solid = Solids.cylinder(RADIUS, 2 * RADIUS, "pin", Frame(Vec3(0.0, 0.0, 0.0), Vec3(cos(TILT), 0.0, sin(TILT)), Vec3.Y))
        .orThrow()
    private val mesh = Tessellator(CHORD).mesh(solid).orThrow()
    private val scene = Scene(listOf(SceneBody("pin", solid, mesh, Rgb(205, 209, 238))))
    private val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)
    private val points = mesh.faces.flatMap { it.positions } + mesh.edges.flatMap { it.points }

    /** An outline down the wall: the side two of its triangles share that turn from one another, and one's normal, off the axes. */
    private val outline: Triple<Vec3, Vec3, Vec3> = mesh.faces.firstNotNullOf { face ->
        val at = face.positions
        val tri = face.triangles
        val normals = (0 until tri.size / 3).map { t ->
            ((at[tri[t * 3 + 1]] - at[tri[t * 3]]) cross (at[tri[t * 3 + 2]] - at[tri[t * 3]])).normalized()
        }
        val sides = HashMap<Pair<Int, Int>, Int>()
        (0 until tri.size / 3).firstNotNullOfOrNull { t ->
            (0 until 3).firstNotNullOfOrNull { k ->
                val (a, b) = tri[t * 3 + k] to tri[t * 3 + (k + 1) % 3]
                val other = sides.put(minOf(a, b) to maxOf(a, b), t)
                val slanted = minOf(kotlin.math.abs(normals[t].x), kotlin.math.abs(normals[t].y)) > SLANT
                if (other != null && slanted && normals[other] dot normals[t] < TURNED) Triple(at[a], at[b], normals[t]) else null
            }
        }
    }

    @Test
    fun aLineIsShownWholeOrNotAtAll() {
        val (from, to, normal) = outline
        // The normal as the line carries it to the GPU: held to a few bits, a little off the triangle's own.
        val held = TurnCode.normalOf(TurnCode.of(normal.x.toFloat(), normal.y.toFloat(), normal.z.toFloat()))
            .let { Vec3(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) }
        // The way along the triangle's plane, square to the line and out from the pin: the eye sits there, looking along it.
        val along = (normal cross (to - from)).normalized().let { if (it dot from < 0.0) -it else it }
        val middle = (from + to) * 0.5
        // The eyes, across the triangle's plane, from which the held normal turns to the eye at one end of the line and
        // away from it at the other.
        val cameras = (-STEPS..STEPS).map { step ->
            val facing = (along * DISTANCE + normal * (step * STEP)).normalized()
            Camera(middle, DISTANCE, atan2(facing.y, facing.x), asin(facing.z))
        }.filter { camera -> (held dot (camera.eye - from) > 0.0) != (held dot (camera.eye - to) > 0.0) }
        assertTrue(cameras.isNotEmpty(), "some eye sees the line's ends apart")
        for (culled in listOf(true, false)) {
            val view = OffscreenView(cullLines = culled)
            val bitmap = Bitmap().apply { check(allocPixels(ImageInfo(WIDTH, HEIGHT, ColorType.BGRA_8888, ColorAlphaType.OPAQUE))) }
            val strays = cameras.mapNotNull { camera ->
                view.draw(frameOf(camera), checkNotNull(bitmap.peekPixels()).addr, bitmap.rowBytes)
                outside(bitmap, camera).takeIf { it > 0 }?.let { "yaw ${camera.yaw}, pitch ${camera.pitch}: $it pixels" }
            }
            assertEquals(emptyList(), strays, "drawn outside the pin, ${if (culled) "culled" else "every line"}")
        }
    }

    @Test
    fun theOutlineIsDownTheWall() {
        val (from, to) = outline
        assertTrue((to - from).length > RADIUS, "a long line, whose ends the eye sees from far apart")
    }

    private fun frameOf(camera: Camera) =
        ModelFrame(scene, emptyList(), look, Framing(camera, WIDTH, HEIGHT), Backdrop(BACKGROUND, null), emptyList())

    /** How many pixels other than the background lie outside the box the pin's points take on the screen. */
    private fun outside(bitmap: Bitmap, camera: Camera): Int {
        val shown = points.mapNotNull { camera.project(it, WIDTH, HEIGHT)?.pixel }
        val (left, right) = shown.minOf { it.x } - MARGIN to shown.maxOf { it.x } + MARGIN
        val (top, bottom) = shown.minOf { it.y } - MARGIN to shown.maxOf { it.y } + MARGIN
        val background = (BACKGROUND.red shl 16) or (BACKGROUND.green shl 8) or BACKGROUND.blue
        var count = 0
        for (y in 0 until HEIGHT) {
            for (x in 0 until WIDTH) {
                val inside = x >= left && x <= right && y >= top && y <= bottom
                if (!inside && bitmap.getColor(x, y) and 0xFFFFFF != background) count++
            }
        }
        return count
    }

    private companion object {
        /** Two triangles turn from one another, as an outline's do, where their normals' cosine is below this. */
        const val TURNED = 0.9999

        /** A normal off both axes, which the few bits a line's normal is held to can only come near. */
        const val SLANT = 0.3
    }
}
