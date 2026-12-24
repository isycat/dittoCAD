package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals

/** How far along the section, in its parameter, the places beside a found nearest are tried, and in how many steps each way. */
private const val BESIDE = 0.01
private const val TRIED = 20

/** How much nearer a place beside the found one may be: as nearly as a search settles. */
private const val SETTLED = 1e-6

/**
 * A trough that bends more sharply at its bottom than it is set off by: the offset folds back on itself there. What is
 * told for a point's nearest on it has nothing nearer beside it all the same. Whole steps bounced between the same two
 * places, and the last of them was told: a point a third of a millimetre off the offset was said to lie on it, and a
 * path was traced there.
 */
class FoldedOffsetFootTest {
    private val trough = BSplineSurface(
        2,
        1,
        listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
        listOf(0.0, 0.0, 1.0, 1.0),
        listOf(Vec3(-1.0, 0.0, 1.5), Vec3(0.0, 0.0, -1.5), Vec3(1.0, 0.0, 1.5)).map { listOf(it, it + Vec3(0.0, 4.0, 0.0)) },
    )

    @Test
    fun aPointByTheFoldHasNothingNearerBesideItsFoot() {
        val up = trough.normal(Vec2(0.5, 0.5)).z
        val offset = OffsetSurface(trough, 0.5 * up)
        // Beside the middle, not on it: there both ways down are alike, and a search stands still between them.
        val asked = (-8..8).flatMap { i -> (0..12).map { k -> Vec3(i * 0.05 + 0.01, 2.0, 0.2 + k * 0.1) } }
        val missed = asked.mapNotNull { p ->
            val uv = offset.parameters(p)
            val found = offset.point(uv).distanceTo(p)
            val beside = (-TRIED..TRIED).map { Vec2((uv.x + BESIDE * it / TRIED).coerceIn(0.0, 1.0), uv.y) }
            val nearest = beside.minOf { offset.point(it).distanceTo(p) }
            if (found > nearest + SETTLED) Triple(p, found, nearest) else null
        }
        assertEquals(emptyList(), missed, "points with a nearer place beside the one told")
    }
}
