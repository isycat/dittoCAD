package dittocad.viewport

/**
 * An image's pixels, [width] by [height] from its top left, row by row: red, green, blue and alpha, a byte each, the
 * colours already as strong as their alpha. The same object is the same picture: it is taken to the GPU once.
 */
class Raster(val width: Int, val height: Int, val rgba: ByteArray) {
    init {
        require(rgba.size == width * height * CHANNELS) { "four bytes a pixel" }
    }

    companion object {
        const val CHANNELS = 4
    }
}
