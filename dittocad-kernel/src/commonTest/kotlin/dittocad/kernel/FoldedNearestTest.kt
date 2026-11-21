package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The nearest points of a sheet folded to and fro, as a thread's flank turns past turn: a point beside it lies within
 * the first nearest's reach of many folds, each a search that may start there. One no point beside which may lie
 * nearer than the nearest found yet is not asked where a search from it heads, and every point still finds the
 * nearest of a fine scan.
 */
class FoldedNearestTest {
    private val folds = (0 until FOLDS * 2 + 1).map { k -> Vec3(if (k % 2 == 0) -SWING else SWING, k * PITCH, 0.0) }

    private val folded = BSplineSurface(
        3,
        3,
        cubicKnots(folds.size - 3),
        cubicKnots(1),
        folds.map { at -> (0..3).map { row -> at + Vec3(0.0, 0.0, row * TALL / 3) } },
    )

    private val points = (-6..6).flatMap { a -> (0..FOLDS * 4).map { b -> Vec3(a * SWING / 4, b * PITCH / 2, TALL / 2) } }

    @Test
    fun aPointBesideFoldsModelsOnlyTheFoldsThatMayBeNearer() {
        folded.parameters(Vec3.ZERO)
        val before = folded.modelled
        points.forEach { folded.parameters(it) }
        val modelled = folded.modelled - before
        assertTrue(modelled <= MOST_MODELLED, "the points beside the folds modelled $modelled of the spread")
    }

    @Test
    fun everyPointBesideFoldsFindsTheNearestOfAScan() {
        val scan = (0..SCAN).map { folded.point(Vec2(it / SCAN.toDouble(), 0.5)) }
        val missed = points.filter { p -> folded.point(folded.parameters(p)).distanceTo(p) > scan.minOf { it.distanceTo(p) } + SLACK }
        assertEquals(emptyList(), missed)
    }
}

private const val FOLDS = 8
private const val SWING = 4.0
private const val PITCH = 1.0
private const val TALL = 6.0
private const val SCAN = 8000
private const val SLACK = 1e-5

/** Over the 8 414 the points model, and under the 10 866 they modelled when every dip nearer than the first nearest was. */
private const val MOST_MODELLED = 9_000L
