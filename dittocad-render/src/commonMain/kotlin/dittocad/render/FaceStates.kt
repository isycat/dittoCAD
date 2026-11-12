package dittocad.render

import de.fabmax.kool.pipeline.BufferedImageData2d
import de.fabmax.kool.pipeline.MipMapping
import de.fabmax.kool.pipeline.SamplerSettings
import de.fabmax.kool.pipeline.TexFormat
import de.fabmax.kool.pipeline.Texture2d
import de.fabmax.kool.util.Uint8Buffer
import dittocad.viewport.Look
import dittocad.viewport.Scene
import kotlin.math.roundToInt

private const val RGBA = 4

/** Where a texel's alpha lies among its four bytes. */
private const val ALPHA = 3
private const val LEVELS = 255
private const val FACES_PER_ROW = STATE_ROW / TEXELS_PER_FACE

/**
 * Every face's state on the GPU, by face id: its own colour and opacity, and its mark's colour and weight. Hovering,
 * selecting or fading a face changes this texture, never a mesh.
 */
internal class FaceStates {
    var texture: Texture2d = textureOf(1)
        private set
    private var buffer: Uint8Buffer = Uint8Buffer(STATE_ROW * RGBA)
    private var rows = 1
    private var shown: Pair<Scene, Look>? = null

    /** Writes [scene]'s faces with [look]'s marks, where either changed; true where [texture] is a new one to bind. */
    fun show(scene: Scene, look: Look): Boolean {
        if (shown?.let { it.first === scene && it.second === look } == true) return false
        shown = scene to look
        val needed = (scene.faces.size + 1 + FACES_PER_ROW - 1) / FACES_PER_ROW
        val grown = needed > rows
        if (grown) {
            rows = needed
            buffer = Uint8Buffer(STATE_ROW * rows * RGBA)
            texture.release()
            texture = textureOf(rows)
        }
        write(0, 0, 0, 0, LEVELS)
        writeMark(0, 0, 0, 0, 0)
        var id = 1
        scene.bodies.forEach { body ->
            body.mesh.faces.forEach { face ->
                val colour = body.colorOf(face.face)
                val mark = look.marks.getOrNull(id)
                val opacity = mark?.opacity?.takeIf { it < 1.0 }?.let { (it.coerceAtLeast(0.0) * LEVELS).toInt() } ?: LEVELS
                write(id, colour.red, colour.green, colour.blue, opacity)
                writeMark(
                    id,
                    mark?.color?.red ?: 0,
                    mark?.color?.green ?: 0,
                    mark?.color?.blue ?: 0,
                    mark?.let { (it.weight.coerceIn(0.0, 1.0) * LEVELS).roundToInt() } ?: 0,
                )
                id++
            }
        }
        texture.uploadLazy(BufferedImageData2d(buffer, STATE_ROW, rows, TexFormat.RGBA))
        return grown
    }

    private fun write(id: Int, red: Int, green: Int, blue: Int, alpha: Int) = put(id * TEXELS_PER_FACE, red, green, blue, alpha)

    private fun writeMark(id: Int, red: Int, green: Int, blue: Int, weight: Int) = put(id * TEXELS_PER_FACE + 1, red, green, blue, weight)

    private fun put(texel: Int, red: Int, green: Int, blue: Int, alpha: Int) {
        val at = texel * RGBA
        buffer[at] = red.toUByte()
        buffer[at + 1] = green.toUByte()
        buffer[at + 2] = blue.toUByte()
        buffer[at + ALPHA] = alpha.toUByte()
    }

    fun release() = texture.release()

    private companion object {
        fun textureOf(rows: Int) = Texture2d(
            TexFormat.RGBA,
            MipMapping.Off,
            SamplerSettings().nearest(),
            "face states $rows",
        ).apply { uploadLazy(BufferedImageData2d(Uint8Buffer(STATE_ROW * rows * RGBA), STATE_ROW, rows, TexFormat.RGBA)) }
    }
}
