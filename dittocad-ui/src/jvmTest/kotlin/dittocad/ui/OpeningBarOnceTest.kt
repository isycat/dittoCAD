package dittocad.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Owner. Opening a file of several parts fills one bar from empty to full once: each part's volumes meshed add to it,
 * whichever part meshes first, and it never goes back, nor starts again for the next part.
 */
class OpeningBarOnceTest {
    @Test
    fun aFileOfSeveralPartsFillsTheBarOnceAndNeverGoesBack() {
        val count = OpenCount(PARTS.size)
        val filled = BarFilled()
        val shown = mutableListOf(filled.to(barShare(count.now)))
        // Every part's count found first, as parts mesh side by side, then their volumes meshed in turn.
        val parts = PARTS.map { count.part(it) to it }
        parts.forEach { (meshed, volumes) -> repeat(volumes) { shown += filled.to(barShare(meshed())) } }
        shown += filled.to(barShare(null))
        assertEquals(0f, shown.first(), "empty as making begins")
        assertEquals(1f, shown.last(), "full once it is shown")
        assertTrue(shown.zipWithNext().all { (was, now) -> now >= was }, "never back: $shown")
        assertEquals(1f, count.now.share, 1e-6f, "all parts meshed fill it whole")
        assertEquals(PARTS.sum(), count.now.meshed)
        assertEquals(PARTS.sum(), count.now.of)
    }

    @Test
    fun aLateCountFromOnePartNeverTakesTheBarBack() {
        val count = OpenCount(2)
        val filled = BarFilled()
        val first = count.part(2)
        val second = count.part(2)
        val early = first()
        val later = second()
        assertEquals(later.share, filled.to(later.share))
        assertEquals(later.share, filled.to(early.share), "a count come late shows no less than the bar already showed")
    }

    /** Parts meshed one after another, each counting its volumes only as it begins: the first done fills not the bar. */
    @Test
    fun partsMeshedInTurnFillTheBarOnlyWhenTheLastIsDone() {
        val count = OpenCount(PARTS.size)
        val filled = BarFilled()
        val shown = mutableListOf<Float>()
        PARTS.forEach { volumes ->
            val meshed = count.part(volumes)
            shown += filled.to(count.now.share)
            repeat(volumes) { shown += filled.to(barShare(meshed())) }
        }
        assertTrue(shown.dropLast(1).all { it < 1f }, "full before the last part was meshed: $shown")
        assertEquals(1f, shown.last(), 1e-6f, "full once every part is")
        assertTrue(shown.zipWithNext().all { (was, now) -> now >= was }, "never back: $shown")
    }

    /**
     * The words never say more is done than the bar shows: "81 of 81 volumes" stood over a bar not half full while parts
     * still to begin had volumes nobody had counted (owner, 2026-12-02).
     */
    @Test
    fun theWordsAndTheBarAgree() {
        val count = OpenCount(2)
        val first = count.part(3)
        repeat(3) { first() }
        val one = count.now
        assertEquals(null, one.of, "a part still to begin: how many volumes there are is not said")
        assertEquals("Meshing: 3 volumes so far", stageOf(one))
        val second = count.part(5)
        repeat(2) { second() }
        val both = count.now
        assertEquals("Meshing 5 of 8 volumes", stageOf(both))
        assertEquals(5f / 8f, both.share, 1e-6f, "the bar fills as the words count")
    }

    private companion object {
        val PARTS = listOf(3, 0, 5, 1)
    }
}
