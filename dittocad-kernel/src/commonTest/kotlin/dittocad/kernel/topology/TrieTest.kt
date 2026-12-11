package dittocad.kernel.topology

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A trie answers every lookup as a map changed the same way does, with keys whose hashes collide or share their first bits. */
class TrieTest {
    /** A key whose hash is [hash] alone: many keys share one, all the way down. */
    private class Key(val id: Int, private val hash: Int) {
        override fun hashCode(): Int = hash

        override fun equals(other: Any?): Boolean = other is Key && other.id == id
    }

    @Test
    fun putsAndRemovesAnswerAsAMapDoes() {
        // Hashes from few distinct values: entries collide whole, and others share all but their last bits.
        HASHES.forEach { hashes ->
            val random = Random(hashes.size)
            val keys = (0 until KEYS).map { Key(it, hashes[random.nextInt(hashes.size)]) }
            val (trie, map) = (0 until STEPS).fold(Trie.empty<Key, Int>() to mapOf<Key, Int>()) { (trie, map), step ->
                val key = keys[random.nextInt(keys.size)]
                if (random.nextBoolean()) trie.put(key, step) to map + (key to step) else trie.remove(key) to map - key
            }
            assertEquals(map.size, trie.size, "entries")
            keys.forEach { key -> assertEquals(map[key], trie[key], "the value of key ${key.id}") }
        }
    }

    @Test
    fun aMapPutIntoIsLeftAsItWas() {
        val first = (0 until KEYS).fold(Trie.empty<Key, Int>()) { trie, i -> trie.put(Key(i, i), i) }
        val second = first.remove(Key(0, 0)).put(Key(1, 1), -1)
        assertEquals(0, first[Key(0, 0)])
        assertEquals(1, first[Key(1, 1)])
        assertNull(second[Key(0, 0)])
        assertEquals(-1, second[Key(1, 1)])
        assertEquals(KEYS, first.size)
        assertEquals(KEYS - 1, second.size)
    }

    private companion object {
        const val KEYS = 300
        const val STEPS = 5000
        val HASHES = listOf(
            listOf(7),
            listOf(0, 1 shl 30, 1 shl 31, (1 shl 30) or 1),
            (0 until KEYS).map { it * 32 },
            (0 until KEYS).map { it * 7919 },
        )
    }
}
