package dittocad.kernel

import dittocad.kernel.diagnostics.unlessDropped
import dittocad.kernel.diagnostics.wanting
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.DisplacingWork
import dittocad.kernel.geometry.displaced
import dittocad.kernel.geometry.refined
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/** How many points along each rim of the patch say how far it goes. */
private const val ALONG = 24

/** How many points each way across the patch are asked where it went. */
private const val ACROSS = 12

/**
 * A patch's net moved so that points of its rims go where they are asked to, the rest of it as a guess of the move
 * says: the whole patch with a translation, and its rims, along the net or trimmed across it, with a move that grows
 * round them.
 */
class DisplacingTest {
    /** A bicubic bump over 30 by 20, of five by six control points. */
    private val bump = BSplineSurface(
        3,
        3,
        listOf(0.0, 0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0, 1.0),
        listOf(0.0, 0.0, 0.0, 0.0, 1.0 / 3.0, 2.0 / 3.0, 1.0, 1.0, 1.0, 1.0),
        (0 until 5).map { i -> (0 until 6).map { j -> Vec3(i * 7.5, j * 4.0, 3.0 * sin(i * 0.7) * cos(j * 0.5)) } },
    )

    private val rims: List<Vec2> = (0..ALONG).flatMap { k ->
        val t = k.toDouble() / ALONG
        listOf(Vec2(t, 0.0), Vec2(t, 1.0), Vec2(0.0, t), Vec2(1.0, t))
    }

    private val inside: List<Vec2> = (1 until ACROSS).flatMap { i ->
        (1 until ACROSS).map { j -> Vec2(i.toDouble() / ACROSS, j.toDouble() / ACROSS) }
    }

    @Test
    fun aTranslationOfItsRimsCarriesTheWholePatch() {
        val by = Vec3(0.3, -0.2, 0.5)
        val moved = bump.displaced(rims.map { it to by }) { by }
        val worst = (rims + inside).maxOf { uv -> moved.point(uv).distanceTo(bump.point(uv) + by) }
        assertTrue(worst <= 1e-12, "farthest from carried: $worst")
    }

    /** The rims grow from the patch's middle as the guess grows the net: the inside goes as far as the rims and no further. */
    @Test
    fun rimsMovedAsTheyGrowAreFollowedAndTheInsideBendsNoMore() {
        // Each rim point goes out from the patch's middle by a tenth of a millimetre per ten of its distance from it.
        val middle = bump.point(Vec2(0.5, 0.5))
        val grown = { uv: Vec2 -> (bump.point(uv) - middle) * 0.01 }
        val moved = bump.displaced(rims.map { it to grown(it) }) { (it - middle) * 0.01 }
        val missed = rims.maxOf { uv -> moved.point(uv).distanceTo(bump.point(uv) + grown(uv)) }
        val most = rims.maxOf { grown(it).length }
        val inner = inside.maxOf { uv -> moved.point(uv).distanceTo(bump.point(uv)) }
        assertTrue(missed <= 1e-9, "a rim point missed by $missed")
        assertTrue(inner <= most, "the inside went $inner, the rims at most $most")
    }

    /** A rim that is no line of the net, as a file's patch is trimmed, followed as closely between its points as at them. */
    @Test
    fun aTrimmedRimMovedAsItGrowsIsFollowed() {
        val middle = bump.point(Vec2(0.5, 0.5))
        val grown = { uv: Vec2 -> (bump.point(uv) - middle) * 0.01 }
        val rim = (0 until 4 * ALONG).map { k ->
            val a = 2.0 * PI * k / (4 * ALONG)
            Vec2(0.5 + 0.4 * cos(a), 0.5 + 0.35 * sin(a))
        }
        val moved = bump.displaced(rim.map { it to grown(it) }) { (it - middle) * 0.01 }
        val missed = rim.maxOf { uv -> moved.point(uv).distanceTo(bump.point(uv) + grown(uv)) }
        val between = rim.zipWithNext { a, b -> (a + b) * 0.5 }.maxOf { uv -> moved.point(uv).distanceTo(bump.point(uv) + grown(uv)) }
        assertTrue(maxOf(missed, between) <= 1e-9, "the rim missed by $missed at its points and $between between them")
    }

    /**
     * Rims turned about the patch's middle while the guess says the net stays: the hold on the guess pulls the rims
     * off where they are asked to go by no more than the solve's own rounding, as the corner patch's rims beside the
     * door stop's wall moved 2 mm were followed to 2.7e-7 mm and no nearer.
     */
    @Test
    fun aGuessFarFromTheRimsHoldsThemOffNoFurther() {
        val middle = bump.point(Vec2(0.5, 0.5))
        val (c, s) = cos(0.05) to sin(0.05)
        val turned = { uv: Vec2 ->
            val p = bump.point(uv) - middle
            Vec3(p.x * c - p.y * s, p.x * s + p.y * c, p.z) - p
        }
        val moved = bump.displaced(rims.map { it to turned(it) }) { Vec3.ZERO }
        val missed = rims.maxOf { uv -> moved.point(uv).distanceTo(bump.point(uv) + turned(uv)) }
        assertTrue(missed <= 1e-10, "a rim point missed by $missed")
    }

    @Test
    fun rimTargetsOnRefinedNetFactorOnlyActiveRimControls() {
        val uKnots = (1 until 24).map { it / 24.0 }
        val vKnots = (1 until 24).map { it / 24.0 }
        val fine = bump.refined(uKnots, vKnots)
        val by = Vec3(0.0, 0.0, 0.2)
        val before = DisplacingWork.steps
        val moved = fine.displaced(rims.map { it to by }) { Vec3.ZERO }
        val steps = DisplacingWork.steps - before
        val rimMiss = rims.maxOf { uv -> moved.point(uv).distanceTo(fine.point(uv) + by) }
        val centerMove = moved.point(Vec2(0.5, 0.5)).distanceTo(fine.point(Vec2(0.5, 0.5)))
        assertTrue(rimMiss <= 1e-10, "rim missed by $rimMiss")
        assertTrue(centerMove <= 1e-12, "untouched interior moved by $centerMove")
        assertTrue(steps < 250_000L, "active+RCM Cholesky took too many steps: $steps")
    }

    @Test
    fun displacedStopsPromptlyWhenDropped() {
        val result = unlessDropped { wanting({ false }) { bump.displaced(rims.map { it to Vec3.Z }) { Vec3.ZERO } } }
        assertTrue(result == null, "displaced should stop when no longer wanted")
    }
}
