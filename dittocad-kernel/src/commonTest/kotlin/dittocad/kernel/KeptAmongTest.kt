package dittocad.kernel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** An answer kept with what it was worked out among is worked out again only among others, a null answer as any other. */
class KeptAmongTest {
    @Test
    fun aNullAnswerIsKeptAndWorkedOutAgainOnlyAmongOthers() {
        val kept = KeptAmong<String?>()
        var made = 0
        val ask = { among: Any -> kept.of(among) { made++.let { null } } }
        repeat(3) { assertNull(ask(listOf("a", "b"))) }
        assertEquals(1, made, "a null answer among the same worked out once")
        ask(listOf("a", "c"))
        assertEquals(2, made, "worked out again among others")
    }
}
