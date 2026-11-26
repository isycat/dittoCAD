package dittocad.model

import dittocad.model.evaluation.EditedMap
import dittocad.model.evaluation.edited
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EditedMapTest {
    @Test
    fun anEditedMapIsTheLinkedMapItsChangesWouldMake() {
        val random = Random(7)
        val start = (0 until 40).associateWith { "v$it" }
        var edited: EditedMap<Int, String> = EditedMap.of(start)
        val linked = LinkedHashMap(start)
        repeat(400) { step ->
            val changes = (0 until random.nextInt(1, 6)).associate { random.nextInt(60) to if (random.nextInt(4) == 0) null else "s$step" }
            val earlier = edited
            edited = edited.edited(changes)
            changes.forEach { (key, value) -> if (value == null) linked.remove(key) else linked[key] = value }
            assertEquals(linked.toList(), edited.toList(), "the entries in order after edit $step")
            assertEquals(linked.size, edited.size)
            assertEquals<Map<Int, String>>(linked, edited)
            (0 until 60).forEach { assertEquals(linked[it], edited[it]) }
            assertEquals(changes.keys, edited.changedSince(earlier))
            if (step > 0) assertNull(edited.changedSince(start))
        }
    }

    @Test
    fun aMapEditedOnceSaysWhatChangedSinceThePlainMapItWasMadeOf() {
        val plain = mapOf(1 to "one", 2 to "two")
        assertEquals(setOf(2), plain.edited(mapOf(2 to "other")).changedSince(plain))
    }

    @Test
    fun aKeyPutBackAsTheBaseHadItKeepsItsPlace() {
        val one = "one"
        val map = EditedMap.of(linkedMapOf(1 to one, 2 to "two")).edited(mapOf(1 to "other")).edited(mapOf(1 to one))
        assertEquals(listOf(1 to one, 2 to "two"), map.toList())
    }
}
