package dittocad.ui

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * What a collision search behind the engine says as it goes: once its pairs are found, how many there are and how many of
 * the bodies they read have no mesh yet (each is intersected exactly with every body its box meets), how far it has
 * come every few seconds, and its end. A search on the buggy that went on for minutes said nothing till it ended, and
 * was never seen to.
 */
internal class CollisionSearchTold {
    private val started = TimeSource.Monotonic.markNow()
    private var told = started
    private var begun = false

    /** Said after each step of [search], [collisions] found so far: its end, or how far it has come if a while has passed. */
    fun after(search: Colliding.Search, collisions: Int) {
        if (!begun) {
            begun = true
            println("collision search: started, ${search.pairs} pairs of parts, ${search.unmeshed()} volumes without a mesh yet")
        }
        val counts =
            Language.spoken.pairsOfVolumesIntersectedExactlyApart(
                search.exact,
                search.apart,
                collisions,
                started.elapsedNow().inWholeMilliseconds,
            )
        if (search.done) {
            println("collision search: ${search.pairs} pairs of parts, $counts")
        } else if (told.elapsedNow() >= EVERY) {
            told = TimeSource.Monotonic.markNow()
            println("collision search: ${search.left} of ${search.pairs} pairs of parts left, $counts")
        }
    }

    private companion object {
        val EVERY = 10.seconds
    }
}
