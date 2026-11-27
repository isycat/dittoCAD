package dittocad.model

import dittocad.model.evaluation.EditedList
import dittocad.model.evaluation.appending
import dittocad.model.evaluation.removing
import dittocad.model.evaluation.setting
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class EditedListTest {
    @Test
    fun anEditedListIsTheListItsSettingsWouldMake() {
        val random = Random(11)
        for (size in listOf(1, 31, 32, 33, 1_024, 1_025, 40_000)) {
            val plain = MutableList(size) { "v$it" }
            var edited: List<String> = plain.toList()
            repeat(200) { step ->
                val place = random.nextInt(size)
                plain[place] = "s$step"
                edited = edited.setting(place, "s$step")
            }
            assertEquals<List<String>>(plain, edited, "$size places")
            assertEquals(plain.hashCode(), edited.hashCode())
            assertEquals(plain.toString(), edited.toString())
        }
    }

    @Test
    fun anEditedListIsTheListItsRemovalsAppendsAndSettingsWouldMake() {
        val random = Random(17)
        for (size in listOf(0, 1, 31, 32, 33, 1_024, 1_025, 40_000)) {
            val plain = MutableList(size) { "v$it" }
            var edited: List<String> = plain.toList()
            repeat(600) { step ->
                val choice = random.nextInt(3)
                when {
                    choice == 0 && plain.isNotEmpty() -> random.nextInt(plain.size).let { place ->
                        plain.removeAt(place)
                        edited = edited.removing(place)
                    }
                    choice == 1 || plain.isEmpty() -> {
                        plain += "a$step"
                        edited = edited.appending("a$step")
                    }
                    else -> random.nextInt(plain.size).let { place ->
                        plain[place] = "s$step"
                        edited = edited.setting(place, "s$step")
                    }
                }
            }
            assertEquals<List<String>>(plain, edited, "$size places")
            assertEquals(plain.indices.map { plain[it] }, edited.indices.map { edited[it] }, "$size places, each read")
        }
    }

    @Test
    fun aRemovalLeavesTheListItWasMadeFromAsItWas() {
        val first = EditedList.of(List(100) { it })
        val second = first.removing(40).appending(-1)
        assertEquals(List(100) { it }, first)
        assertEquals(List(100) { it }.filter { it != 40 } + -1, second)
        assertNull(second.changedSince(first), "places moved: any may have changed")
        assertEquals(List(1_100) { false }.drop(1) + true, EditedList.filled(1_100, false).removing(0).appending(true))
    }

    @Test
    fun aSettingLeavesTheListItWasMadeFromAsItWas() {
        val first = EditedList.of(List(100) { it })
        val second = first.setting(70, -1)
        assertEquals(70, first[70])
        assertEquals(-1, second[70])
        assertSame(first, EditedList.of(first), "an edited list is made a tree once")
    }

    @Test
    fun aSetListSaysWhichPlaceItChangedSinceTheListItWasSetFrom() {
        val plain = List(50) { it }
        val first = plain.setting(7, -7)
        val second = first.setting(30, -30)
        assertEquals(setOf(7), first.changedSince(plain))
        assertEquals(setOf(30), second.changedSince(first))
        assertNull(second.changedSince(plain), "set twice since: any place may have changed")
        assertNull(EditedList.of(plain).changedSince(plain), "made a tree, set from no list")
    }

    @Test
    fun aFilledListHoldsItsValueEverywhereTillSet() {
        for (size in listOf(0, 1, 32, 33, 1_100, 70_000)) {
            val filled = EditedList.filled(size, false)
            assertEquals(List(size) { false }, filled)
            if (size > 0) {
                val set = filled.setting(size - 1, true)
                assertEquals(List(size) { it == size - 1 }, set)
                assertEquals(List(size) { false }, filled, "the filled list as it was")
            }
        }
    }

    @Test
    fun aPlaceOutsideTheListIsRefused() {
        val list = EditedList.of(listOf(1, 2, 3))
        assertFailsWith<IndexOutOfBoundsException> { list[3] }
        assertFailsWith<IndexOutOfBoundsException> { list.setting(-1, 0) }
    }
}
