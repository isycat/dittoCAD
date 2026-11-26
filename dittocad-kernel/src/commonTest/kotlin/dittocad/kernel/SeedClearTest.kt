package dittocad.kernel

import dittocad.kernel.geometry.SeedsWeighed
import dittocad.kernel.geometry.clearOf
import kotlin.test.Test
import kotlin.test.assertEquals

/** A seed search's clearance is the same whatever order the pieces of the surface are weighed in (decision 13). */
class SeedClearTest {
    /** A piece: how far the point lies outside its box, its cover, and how far its nearest of the spread lies. */
    private class Piece(val gap: Double, val cover: Double, val least: Double)

    private val pieces = listOf(
        Piece(gap = 0.0, cover = 0.4, least = 1.0),
        Piece(gap = 0.2, cover = 2.0, least = 1.5),
        Piece(gap = 0.9, cover = 0.1, least = 3.0),
        Piece(gap = 0.5, cover = 1.2, least = 1.1),
        Piece(gap = 1.4, cover = 3.0, least = 2.0),
        Piece(gap = 0.1, cover = 0.0, least = 4.0),
    )

    /** Weighed one after another as a tree's walk offers them, each to the nearest found yet, then the clearance. */
    private fun clearance(order: List<Int>): Double {
        val weighed = SeedsWeighed()
        var nearest = Double.POSITIVE_INFINITY
        order.forEach { at ->
            val piece = pieces[at]
            if (piece.gap > nearest) return@forEach
            val found = if (piece.least < nearest) piece.least else nearest
            weighed.add(at, piece.gap, piece.cover, found, nearest)
            nearest = minOf(nearest, found)
        }
        return clearOf(nearest, weighed) { at, ceiling -> if (pieces[at].least < ceiling) pieces[at].least else ceiling }
    }

    private fun orders(left: List<Int>): List<List<Int>> =
        if (left.isEmpty()) listOf(emptyList()) else left.flatMap { first -> orders(left - first).map { listOf(first) + it } }

    @Test
    fun theClearanceIsTheSameWhateverOrderThePiecesAreWeighedIn() {
        val nearest = pieces.minOf { it.least }
        // The least, over the pieces whose boxes come within the nearest, of how far each piece's nearest lies less its cover.
        val expected = pieces.filter { it.gap <= nearest }.minOf { it.least - it.cover }
        orders(pieces.indices.toList()).forEach { order -> assertEquals(expected, clearance(order), "weighed in the order $order") }
    }
}
