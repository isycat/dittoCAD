package dittocad.render

import de.fabmax.kool.pipeline.TexFormat
import de.fabmax.kool.util.Uint8Buffer
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * A texture the renderer fills itself is never named by hashing its bytes: the face states' texture was, on the GPU's
 * thread, each time it grew (a stall in the buggy's first turn, 2026-11-26).
 */
class ImageIdTest {
    @Test
    fun twoImagesOfTheSameBytesHaveTwoIds() {
        val (first, second) = List(2) { imageOf(Uint8Buffer(RGBA_BYTES), 1, 1, TexFormat.RGBA) }
        assertNotEquals(first.id, second.id, "the same bytes uploaded twice are two images")
    }

    @Test
    fun noTextureIsMadeOfImageDataNamedByItsBytes() {
        val hashed = File("src/commonMain/kotlin").walk()
            .filter { it.isFile && it.name != "Images.kt" && it.readText().contains("BufferedImageData2d(") }
            .map { it.name }.toList()
        assertEquals(emptyList(), hashed, "image data built without its own id, so hashed for one")
    }

    private companion object {
        const val RGBA_BYTES = 4
    }
}
