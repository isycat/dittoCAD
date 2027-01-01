package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.MarkLayer
import dittocad.viewport.ModelFrame
import dittocad.viewport.Raster
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.Sheet
import org.jetbrains.skia.Bitmap
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDTH = 400
private const val HEIGHT = 300

/** An image lies on a box's top, in depth with it: unlit, the right way up, whole over the face, and hidden by what is before it. */
class ImagePictureTest {
    private val box = Solids.box(Vec3(80.0, 60.0, 20.0), "box").orThrow()
    private val scene = Scene(listOf(SceneBody("box", box, Tessellator(0.01).mesh(box).orThrow(), Rgb(118, 115, 198))))
    private val middle = Vec3(40.0, 30.0, 20.0)

    // Red and green above, blue and clear below.
    private val raster = Raster(
        2,
        2,
        listOf(RED, GREEN, BLUE, 0).flatMap { argb -> listOf(16, 8, 0, 24).map { (argb ushr it).toByte() } }.toByteArray(),
    )

    private fun frame(camera: Camera, sheet: Sheet, over: Int = 0, mark: Mark? = null) = ModelFrame(
        scene,
        listOf(sheet),
        Look(List(scene.faces.size + 1) { mark }, Rgb(14, 15, 18), 1.0, listOf(over)),
        Framing(camera, WIDTH, HEIGHT),
        Backdrop(Rgb(30, 30, 30), null),
        emptyList(),
    )

    private fun lying(at: Vec3 = middle, overFaded: Boolean = false) = Sheet.rectangle(at, Vec3.X * 30.0, Vec3.Y * 20.0, raster, overFaded)

    private fun seen(camera: Camera, point: Vec3, over: Int = 0): List<Int> = seen(frame(camera, lying(), over), camera, point)

    private fun seen(frame: ModelFrame, camera: Camera, point: Vec3): List<Int> {
        val bytes = checkNotNull(Bitmap.makeFromImage(ReadbackImage().pictureOf(frame)).readPixels())
        val pixel = checkNotNull(camera.project(point, WIDTH, HEIGHT)).pixel
        val at = (pixel.y.toInt() * WIDTH + pixel.x.toInt()) * 4
        return listOf(2, 1, 0).map { bytes[at + it].toInt() and 0xff }
    }

    private fun assertNear(expected: List<Int>, got: List<Int>, what: String) =
        assertTrue(expected.zip(got).all { (a, b) -> abs(a - b) <= 2 }, "$what: expected $expected, got $got")

    private val above = Camera(target = middle, distance = 150.0, yaw = -Math.PI / 2, pitch = 1.2)

    @Test
    fun itShowsItsPixelsWhereTheyLieOnTheFace() {
        // Well within a quarter of the image, away from where two of its four pixels blend.
        assertNear(listOf(255, 0, 0), seen(above, middle + Vec3(-26.0, 17.0, 0.0)), "its top left")
        assertNear(listOf(0, 255, 0), seen(above, middle + Vec3(26.0, 17.0, 0.0)), "its top right")
        assertNear(listOf(0, 0, 255), seen(above, middle + Vec3(-26.0, -17.0, 0.0)), "its bottom left")
        val clear = seen(above, middle + Vec3(26.0, -17.0, 0.0))
        assertNear(seen(above, middle + Vec3(35.0, 0.0, 0.0)), clear, "the face through its clear corner")
        assertNear(listOf(128, 128, 0), seen(above, middle + Vec3(-26.0, 17.0, 0.0), 0x8000ff00.toInt()), "the colour laid over it")
    }

    @Test
    fun theModelHidesItFromBelow() {
        val below = above.copy(pitch = -1.2)
        val got = seen(below, middle + Vec3(-26.0, 17.0, 0.0))
        assertTrue(got[0] < 200, "the box's underside, not the image: $got")
    }

    @Test
    fun underASketchItIsSeenWholeOverTheFadedModel() {
        val faded = Mark(Rgb(0, 0, 0), 0.0, layer = MarkLayer.FADED)
        val topLeft = middle + Vec3(-26.0, 17.0, 0.0)
        val got = seen(frame(above, lying(overFaded = true), mark = faded), above, topLeft)
        assertNear(listOf(255, 0, 0), got, "its own colour, nothing over it")
        assertTrue(seen(frame(above, lying(), mark = faded), above, topLeft) != got, "in depth, the layer lies over it")
    }

    @Test
    fun itsPixelsGoToTheGpuOnceHoweverItMoves() {
        val view = OffscreenView()
        repeat(12) { view.drawOnly(frame(above, lying(middle + Vec3.X * it.toDouble()))) }
        assertEquals(1, view.rastersTaken)
    }

    private companion object {
        const val RED = 0xffff0000.toInt()
        const val GREEN = 0xff00ff00.toInt()
        const val BLUE = 0xff0000ff.toInt()
    }
}
