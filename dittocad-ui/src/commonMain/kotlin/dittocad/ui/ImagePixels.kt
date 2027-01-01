package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dittocad.exchange.picture.Picture
import dittocad.viewport.Raster
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode

/** The pixels of each of [pictures], read off the window's thread once a picture and kept while it is among them. */
@Composable
internal fun rememberRasters(pictures: Set<Picture>): Map<Picture, Raster> {
    var read by remember { mutableStateOf(emptyMap<Picture, Raster>()) }
    LaunchedEffect(pictures) {
        if (read.keys.any { it !in pictures }) read = read.filterKeys { it in pictures }
        (pictures - read.keys).forEach { picture ->
            withContext(offWindow) { rasterOf(picture) }?.let { read = read + (picture to it) }
        }
    }
    return read
}

/**
 * [picture]'s pixels, turned the way its camera says, halved until neither side is longer than every graphics card
 * takes; null where its file is broken past what it begins with.
 */
internal fun rasterOf(picture: Picture): Raster? = runCatching {
    val image = Image.makeFromEncoded(picture.bytes)
    try {
        val halved = generateSequence(0) { it + 1 }.first { maxOf(image.width, image.height) shr it <= LONGEST }
        val (width, height) = maxOf(image.width shr halved, 1) to maxOf(image.height shr halved, 1)
        val bitmap = Bitmap()
        try {
            bitmap.allocPixels(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL, ColorSpace.sRGB))
            val taken = image.scalePixels(checkNotNull(bitmap.peekPixels()), FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), false)
            Raster(width, height, checkNotNull(bitmap.readPixels().takeIf { taken }))
        } finally {
            bitmap.close()
        }
    } finally {
        image.close()
    }
}.getOrNull()

// The longest side of a texture every WebGPU device takes: maxTextureDimension2D among the default limits of its specification.
private const val LONGEST = 8192
