package dittocad.code

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** A text of maths read again, as each frame's sizes and fields read theirs, is found read, never read anew. */
class MathsReadTest {
    @Test
    fun aTextReadAgainIsFoundRead() {
        val text = "width / 2 + 3 mm"
        val first = parseMaths(text)
        val reads = MathsRead.count
        repeat(TIMES) { assertSame(first, parseMaths(text), "read again") }
        assertEquals(reads, MathsRead.count, "texts read anew")
        // Another text with the same words is read as it reads, never as the one kept.
        assertEquals(parseMaths("width / 2 + 3 mm").valueOrNull(), parseMaths(buildString { append("width / 2 + 3 mm") }).valueOrNull())
        assertEquals(true, parseMaths("width /").valueOrNull() == null, "what does not read is still refused")
    }

    private companion object {
        const val TIMES = 50
    }
}
