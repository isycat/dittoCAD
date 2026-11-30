package dittocad.ui

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * What a clash search behind the engine says as it goes: once its pairs are found, how many there are and how many of
 * the bodies they read have no mesh yet (each is intersected exactly with every body its box meets), how far it has
 * come every few seconds, and its end. A search on the buggy that went on for minutes said nothing till it ended, and
 * was never seen to.
 */
internal class ClashSearchTold {
    private val started = TimeSource.Monotonic.markNow()
    private var told = started
    private var begun = false

    /** Said after each step of [search], [clashes] found so far: its end, or how far it has come if a while has passed. */
    fun after(search: Clashing.Search, clashes: Int) {
        if (!begun) {
            begun = true
            println("clash search: started, ${search.pairs} pairs of parts, ${search.unmeshed()} volumes without a mesh yet")
        }
        val counts = "${search.exact} pairs of volumes intersected exactly, ${search.apart} apart by their meshes, $clashes clashes, " +
            "${started.elapsedNow().inWholeMilliseconds} ms"
        if (search.done) {
            println("clash search: ${search.pairs} pairs of parts, $counts")
        } else if (told.elapsedNow() >= EVERY) {
            told = TimeSource.Monotonic.markNow()
            println("clash search: ${search.left} of ${search.pairs} pairs of parts left, $counts")
        }
    }

    private companion object {
        val EVERY = 10.seconds
    }
}
