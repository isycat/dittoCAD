package dittocad.ui

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The best of many places, scored as few times as the answer allows, is the one scoring every place finds. */
class RankedTest {
    @Test
    fun theBestScoredIsTheFirstHighestScoringEveryItemFindsTiesAndAll() {
        val random = Random(7)
        repeat(2_000) { round ->
            // Few values, so scores tie often; a costly part that is either all of its best or none of it.
            val items = List(random.nextInt(0, 30)) { random.nextInt(0, 4).toDouble() to random.nextBoolean() }
            val score = { (cheap, seen): Pair<Double, Boolean> -> cheap * 0.25 + if (seen) 3.0 else 0.0 }
            val expected = items.withIndex().maxByOrNull { score(it.value) }?.index
            val found = bestScored(items.withIndex().toList(), { 3.0 + it.value.first * 0.25 }) { score(it.value) }?.index
            assertEquals(expected, found, "round $round: $items")
        }
    }

    @Test
    fun placesThatCannotBeatTheBestFoundAreNeverScored() {
        val items = List(1_000) { it.toDouble() / 1_000 }
        var scored = 0
        // The highest cheap part is seen: no other place can beat it.
        val best = bestScored(items, { it + 3.0 }) {
            scored++
            it + if (it > 0.99) 3.0 else 0.0
        }
        assertEquals(items.last(), best)
        assertTrue(scored <= 1, "$scored of ${items.size} places scored")
    }

    @Test
    fun aScoreThatStopsOnceItCannotBeatTheBestStillFindsTheBest() {
        val random = Random(11)
        repeat(2_000) { round ->
            // What it is over (0 to 3, ten each) counts most, then whether it is seen (3), then a little of its own.
            val items = List(random.nextInt(0, 30)) { Triple(random.nextInt(0, 4), random.nextBoolean(), random.nextInt(0, 5) * 0.1) }
            val score = { (over, seen, own): Triple<Int, Boolean, Double> -> over * 10.0 + (if (seen) 3.0 else 0.0) + own }
            val expected = items.withIndex().maxByOrNull { score(it.value) }?.index
            var seenAsked = 0
            val found = bestScoring(items.withIndex().toList(), { 33.0 + it.value.third }) { (_, item), best ->
                val atMost = item.first * 10.0 + 3.0 + item.third
                if (beaten(atMost, best)) return@bestScoring atMost
                seenAsked++
                score(item)
            }?.index
            assertEquals(expected, found, "round $round: $items")
            assertTrue(seenAsked <= items.size, "round $round")
        }
    }
}
