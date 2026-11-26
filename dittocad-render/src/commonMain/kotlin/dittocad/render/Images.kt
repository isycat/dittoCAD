package dittocad.render

import de.fabmax.kool.pipeline.BufferedImageData2d
import de.fabmax.kool.pipeline.TexFormat
import de.fabmax.kool.util.Buffer
import de.fabmax.kool.util.UniqueId

/**
 * Image data for a texture the renderer fills itself, under an id of its own: without one, kool names the image by
 * hashing every byte it holds, on the thread that uploads it, which costs a whole texture's read each frame it changes.
 */
internal fun imageOf(data: Buffer, width: Int, height: Int, format: TexFormat) =
    BufferedImageData2d(data, width, height, format, UniqueId.nextId("dittoCAD image"))
