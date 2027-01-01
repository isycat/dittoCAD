package dittocad.render

import de.fabmax.kool.pipeline.MipMapping
import de.fabmax.kool.pipeline.SamplerSettings
import de.fabmax.kool.pipeline.TexFormat
import de.fabmax.kool.pipeline.Texture2d
import de.fabmax.kool.util.Uint8Buffer
import dittocad.viewport.Raster

/** The textures of the pictures shown, each taken to the GPU once, however often its sheet moves or grows. */
internal class RasterTextures {
    private val held = HashMap<Raster, Texture2d>()

    /** How many pictures were taken to the GPU: counted by a test. */
    var taken = 0
        private set

    fun of(raster: Raster): Texture2d = held.getOrPut(raster) {
        taken++
        val pixels = Uint8Buffer(raster.rgba.size).also { it.put(raster.rgba) }
        Texture2d(TexFormat.RGBA, MipMapping.Full, SamplerSettings().clamped(), "image").also {
            it.uploadLazy(imageOf(pixels, raster.width, raster.height, TexFormat.RGBA))
        }
    }

    /** Lets go of every picture but [shown]. */
    fun keep(shown: Set<Raster>) = held.keys.filter { it !in shown }.forEach { held.remove(it)?.release() }
}
