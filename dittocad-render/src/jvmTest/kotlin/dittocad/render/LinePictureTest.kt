package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.GridLine
import dittocad.viewport.GridLines
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Projection
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import org.jetbrains.skia.Bitmap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDTH = 640
private const val HEIGHT = 480

/** The views a cylinder is looked at from, turned about its axis: wherever its wall is held in pieces, one sees the join. */
private const val TURNS = 8

/** How far from the wall's outlines its pixels are looked at, and how much darker than its neighbours a pixel of a line is. */
private const val FROM_OUTLINE = 6
private const val DARKER = 12

/** How much brighter than the background a pixel of the grid's line is, and how far beside its place it is looked for. */
private const val LIT = 40
private const val BESIDE = 3

/**
 * Lines as the owner saw them wrong (2026-11-13): a line down a cylinder's wall, where the wall is held as two faces; and
 * a grid's lines gone near the eye, where a line passes behind it.
 */
class LinePictureTest {
    private fun light(rgb: Int) = ((rgb shr 16 and 0xff) + (rgb shr 8 and 0xff) + (rgb and 0xff)) / 3

    private fun drawn(name: String, frame: ModelFrame): IntArray {
        val bytes = checkNotNull(Bitmap.makeFromImage(ReadbackImage().pictureOf(frame)).readPixels())
        val rgb = IntArray(WIDTH * HEIGHT) { i ->
            (bytes[4 * i + 2].toInt() and 0xff shl 16) or (bytes[4 * i + 1].toInt() and 0xff shl 8) or (bytes[4 * i].toInt() and 0xff)
        }
        // Kept with the build's reports, for a look at what was drawn.
        val picture = java.awt.image.BufferedImage(WIDTH, HEIGHT, java.awt.image.BufferedImage.TYPE_INT_RGB)
        picture.setRGB(0, 0, WIDTH, HEIGHT, rgb, 0, WIDTH)
        javax.imageio.ImageIO.write(picture, "png", java.io.File("build/reports/render").apply { mkdirs() }.resolve("$name.png"))
        return rgb
    }

    /** Seen square on from any side, the row through a cylinder's middle shows its wall and no line down it. */
    @Test
    fun aCylindersWallShowsNoLineDownIt() {
        val cylinder = Solids.cylinder(30.0, 80.0, "cylinder").orThrow()
        val scene = Scene(listOf(SceneBody("cylinder", cylinder, Tessellator(0.01).mesh(cylinder).orThrow(), Rgb(150, 160, 175))))
        val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)
        val background = light(0xff000000.toInt() or (BACKGROUND.red shl 16) or (BACKGROUND.green shl 8) or BACKGROUND.blue)
        repeat(TURNS) { turn ->
            val angle = 2 * PI * turn / TURNS + 0.1
            val camera = Camera.framing(cylinder.bounds, projection = Projection.ORTHOGRAPHIC)
                .turnedTo(Vec3(kotlin.math.cos(angle), kotlin.math.sin(angle), 0.0))
            val rgb =
                drawn(
                    "line-cylinder-$turn",
                    ModelFrame(scene, emptyList(), look, Framing(camera, WIDTH, HEIGHT), Backdrop(BACKGROUND, null), emptyList()),
                )
            val row = List(WIDTH) { light(rgb[HEIGHT / 2 * WIDTH + it]) }
            val wall = row.indices.filter { abs(row[it] - background) > DARKER }
            assertTrue(wall.size > WIDTH / 8, "turn $turn: the wall shows across ${wall.size} pixels of the row through its middle")
            val inside = (wall.first() + FROM_OUTLINE)..(wall.last() - FROM_OUTLINE)
            val lines = inside.count { x -> row[x] < minOf(row[x - 2], row[x + 2]) - DARKER }
            assertEquals(0, lines, "turn $turn: pixels of a line down the wall, between its outlines")
        }
    }

    /**
     * A grid line that runs from under the view's middle towards the eye and on behind it is drawn all the way to the
     * picture's edge: in every row from the middle down, a lit pixel where the line is.
     */
    @Test
    fun aGridLinePassingBehindTheEyeIsDrawnUpToThePicturesEdge() {
        val box = Solids.box(Vec3(1.0, 1.0, 1.0), "speck").orThrow()
        val scene = Scene(listOf(SceneBody("speck", box, Tessellator(0.01).mesh(box).orThrow(), Rgb(150, 160, 175))))
        val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)
        val camera = Camera(target = Vec3(0.0, 0.0, 0.0), distance = 200.0, yaw = 0.3, pitch = 0.5)
        // Along the ground from well beyond the view's middle, under the eye, to as far again behind it.
        val towards = Vec3(camera.eye.x, camera.eye.y, 0.0)
        val line = GridLine(towards * -1.0, towards * 3.0, 0xffffffff.toInt())
        val grid = GridLines(listOf(line), Vec3(0.0, 0.0, 0.0), 1e6, 1f)
        val rgb =
            drawn(
                "line-grid-behind",
                ModelFrame(scene, emptyList(), look, Framing(camera, WIDTH, HEIGHT), Backdrop(BACKGROUND, grid), emptyList()),
            )
        val background = light(rgb[0])
        val dark = (HEIGHT / 2 + 20 until HEIGHT - 2).count { y ->
            (-BESIDE..BESIDE).none { light(rgb[y * WIDTH + WIDTH / 2 + it]) > background + LIT }
        }
        assertEquals(0, dark, "rows below the view's middle where the line towards the eye is not drawn")
    }
}
