package dittocad.exchange.picture

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/** A picture's size is read from what its file begins with, each kind as real encoders write a picture 7 wide and 5 high. */
class PictureTest {
    @Test
    fun everyKindGivesItsSize() = FILES.forEach { (kind, text) ->
        val picture = Picture.of(Base64.decode(text))
        assertEquals(if (kind == TURNED) 5 to 7 else 7 to 5, picture?.let { it.wide to it.high }, kind)
    }

    @Test
    fun aFileCutShortOrOfAnotherKindIsNoPicture() {
        FILES.values.map(Base64::decode).forEach { bytes -> (0..9).forEach { assertNull(Picture.of(bytes.copyOf(it))) } }
        assertNull(Picture.of("ISO-10303-21;".encodeToByteArray()))
        // A length of nothing would have the segments read for ever.
        assertNull(Picture.of(byteArrayOf(-1, -40, -1, -32, 0, 0)))
    }

    @Test
    fun picturesOfTheSameBytesAreEqual() {
        val bytes = Base64.decode(FILES.getValue("png"))
        assertEquals(Picture.of(bytes), Picture.of(bytes.copyOf()))
        assertNotEquals(Picture.of(bytes), Picture.of(Base64.decode(FILES.getValue("gif"))))
    }

    private companion object {
        const val TURNED = "a photograph taken on its side"
        val FILES = mapOf(
            "png" to
                "iVBORw0KGgoAAAANSUhEUgAAAAcAAAAFCAIAAAAG+GGPAAAAFElEQVR4nGM8ISfHgAGYMIWoIgoAcO4BDp5SBC0AAAAASUVORK5CYII=",
            "gif" to
                "R0lGODdhBwAFAIEAAMgeHgAAAAAAAAAAACwAAAAABwAFAAAIDAABCBxIsKDBgwcDAgA7",
            "bmp" to
                "Qk2uAAAAAAAAADYAAAAoAAAABwAAAAUAAAABABgAAAAAAHgAAADEDgAAxA4AAAAAAAAAAAAAHh7IHh7IHh7IHh7IHh7IHh7IHh7IAAAAHh7IHh" +
                "7IHh7IHh7IHh7IHh7IHh7IAAAAHh7IHh7IHh7IHh7IHh7IHh7IHh7IAAAAHh7IHh7IHh7IHh7IHh7IHh7IHh7IAAAAHh7IHh7IHh7IHh7IHh7I" +
                "Hh7IHh7IAAAA",
            "lossy webp" to
                "UklGRjoAAABXRUJQVlA4IC4AAACwAQCdASoHAAUAAUAmJaACdLoABDAAAP7x3I/4DdfFtMv/vYL/3YL/3YL/WwAA",
            "lossless webp" to
                "UklGRh4AAABXRUJQVlA4TBEAAAAvBgABAAdQjyLXo/+BiOh/AAA=",
            "jpeg" to
                "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAP////////////////////////////////////////////////////////////////////////////" +
                "//////////2wBDAf//////////////////////////////////////////////////////////////////////////////////////wAARCAAF" +
                "AAcDASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAH/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/8QAFQEBAQAAAAAAAAAAAAAAAAAAAQL/xA" +
                "AUEQEAAAAAAAAAAAAAAAAAAAAA/9oADAMBAAIRAxEAPwCABb//2Q==",
            TURNED to
                "/9j/4AAQSkZJRgABAQAAAQABAAD/4QAiRXhpZgAATU0AKgAAAAgAAQESAAMAAAABAAYAAAAAAAD/2wBDAP////////////////////////////" +
                "//////////////////////////////////////////////////////////2wBDAf//////////////////////////////////////////////" +
                "////////////////////////////////////////wAARCAAFAAcDASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAH/xAAUEAEAAAAAAA" +
                "AAAAAAAAAAAAAA/8QAFQEBAQAAAAAAAAAAAAAAAAAAAQL/xAAUEQEAAAAAAAAAAAAAAAAAAAAA/9oADAMBAAIRAxEAPwCABb//2Q==",
            "extended webp" to
                "UklGRoAAAABXRUJQVlA4WAoAAAAYAAAABgAABAAAQUxQSAoAAAABB1CtiAhERP8DVlA4IC4AAACwAQCdASoHAAUAAUAmJaACdLoABDAAAP7x3I" +
                "/4DdfFtMv/vYL/3YL/3YL/WwAARVhJRhoAAABNTQAqAAAACAABARIAAwAAAAEABgAAAAAAAA==",
        )
    }
}
