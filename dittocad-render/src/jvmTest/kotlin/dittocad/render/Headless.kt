package dittocad.render

import de.fabmax.kool.math.Vec2i
import de.fabmax.kool.util.Uint8Buffer
import de.fabmax.kool.scene.Scene as KoolScene

/** Bytes per RGBA pixel of a captured frame. */
private const val RGBA = 4

/** An image the GPU drew off-screen: each pixel's red, green and blue as 8-bit values, rows from the top. */
class Captured(val width: Int, val height: Int, private val rgba: ByteArray) {
    private fun channel(x: Int, y: Int, c: Int) = rgba[(y * width + x) * RGBA + c].toInt() and 0xff

    /** Pixel ([x], [y]) as 0xRRGGBB. */
    fun rgbAt(x: Int, y: Int): Int = channel(x, y, 0) shl 16 or (channel(x, y, 1) shl 8) or channel(x, y, 2)

    /** The face id pixel ([x], [y]) holds, written with [idColor]. */
    fun idAt(x: Int, y: Int): Int = idOf(channel(x, y, 0), channel(x, y, 1), channel(x, y, 2))
}

/** Captures of single kool scenes, drawn by the JVM's one off-screen context. */
object Headless {
    /** Draws the scene [make] makes, alone, into a [width] by [height] image and reads it back; [make] runs on kool's thread. */
    fun capture(width: Int, height: Int, make: () -> KoolScene): Captured = Offscreen.on { ctx ->
        val window = Offscreen.window
        val scene = make()
        window.window.setSize(Vec2i(width, height), 1f)
        window.renderFrame()
        ctx.scenes += scene
        try {
            val image = window.captureFrame(warmupFrames = 1)
            val data = image.data as Uint8Buffer
            Captured(image.width, image.height, ByteArray(image.width * image.height * RGBA) { data[it].toByte() })
        } finally {
            ctx.scenes -= scene
            scene.release()
        }
    }
}
