package dittocad.model.exchange

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a file's blends left as it has them say on opening stays short, whatever the file holds: Wabeco's notice once covered the viewport. */
class BlendNoteTest {
    @Test
    fun aNoticeOfManySolidsNamesFewAndCountsTheRest() {
        val said = (1..29).map { "solid $it: 83 of its blends stay as the file has them" }
        val note = blendNote(said).single()
        assertTrue(note.length < 250, "${note.length} characters: $note")
        assertTrue("solid 1: " in note && "solid 3: " in note && "solid 4: " !in note, note)
        assertTrue(note.endsWith("; and 26 more left as the file has them"), note)
        assertEquals(listOf("solid 1: a; solid 2: b"), blendNote(listOf("solid 1: a", "solid 2: b")))
        assertEquals(emptyList(), blendNote(emptyList()))
    }
}
