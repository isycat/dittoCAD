package dittocad.render

import de.fabmax.kool.pipeline.BufferedImageData2d
import de.fabmax.kool.util.Uint8Buffer
import dittocad.kernel.construct.Solids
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Odd: 4 bytes a pixel make rows that are no whole number of 256 bytes, as a GPU copy's rows must be. */
private const val WIDTH = 333
private const val HEIGHT = 211

/**
 * The model's picture is read back, as a bug report's screenshot reads it, at any width: the GPU's copy pads each row
 * to 256 bytes, and a copy asked for without it ended the process (the deploy's window check, 2026-11-16: "Bytes per
 * row does not respect COPY_BYTES_PER_ROW_ALIGNMENT").
 */
class PictureReadBackTest {
    private val box = Solids.box(Vec3(60.0, 40.0, 20.0), "box").orThrow()
    private val scene = Scene(listOf(SceneBody("box", box, Tessellator(0.01).mesh(box).orThrow(), Rgb(205, 109, 138))))
    private val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)
    private val frame =
        ModelFrame(scene, emptyList(), look, Framing(Camera.framing(box.bounds), WIDTH, HEIGHT), Backdrop(BACKGROUND, null), emptyList())

    @Test
    fun aPictureOfAnOddWidthIsReadBackWholeRowByRow() {
        val view = OffscreenView()
        val pixels = Bitmap().apply { check(allocPixels(ImageInfo(WIDTH, HEIGHT, ColorType.BGRA_8888, ColorAlphaType.OPAQUE))) }
        view.draw(frame, checkNotNull(pixels.peekPixels()).addr, pixels.rowBytes)
        val picture = checkNotNull(view.picture()) as BufferedImageData2d
        assertEquals(WIDTH to HEIGHT, picture.width to picture.height)
        val bytes = picture.data as Uint8Buffer
        val colours = (0 until WIDTH * HEIGHT).map { (bytes[4 * it].toInt() shl 8) or bytes[4 * it + 1].toInt() }.toSet()
        assertTrue(colours.size > 2, "the box is in the picture read back")
        // A row read with another's padding shears the picture: the middle row's middle is the box, not the backdrop.
        val middle = 4 * (HEIGHT / 2 * WIDTH + WIDTH / 2)
        val backdrop = 4 * 0
        assertTrue((0..2).any { bytes[middle + it] != bytes[backdrop + it] }, "the box sits in the middle row")
    }

    /**
     * A picture read back is given an id of its own, never one hashed of every byte read: the hashing held the RC buggy's
     * frames' thread 148 ms (2026-11-26). Two readbacks of the same picture are two ids.
     */
    @Test
    fun aPictureReadBackIsNotHashedForItsId() {
        val view = OffscreenView()
        val pixels = Bitmap().apply { check(allocPixels(ImageInfo(WIDTH, HEIGHT, ColorType.BGRA_8888, ColorAlphaType.OPAQUE))) }
        view.draw(frame, checkNotNull(pixels.peekPixels()).addr, pixels.rowBytes)
        val (first, second) = checkNotNull(view.picture()) to checkNotNull(view.picture())
        assertNotEquals(first.id, second.id, "the same picture read twice has two ids")
    }
}
