package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.SpanPatch
import dittocad.kernel.geometry.spanPatches
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A B-spline surface's knot spans, each a rational Bézier patch, are the surface itself, span by span; and each patch's
 * bounds on its derivatives, to the third order, are at least what any point of the span gives, proven, and no looser
 * than a small factor of the most found: what a trace proves its steps from.
 */
class SpanPatchesTest {
    private val random = Random(5)

    /** A surface of [degreeU] by [degreeV] over random knots, some written more than once, its weights random where [rational]. */
    private fun surface(degreeU: Int, degreeV: Int, rational: Boolean): BSplineSurface {
        val knots = { degree: Int, inner: Int ->
            val breaks = (List(inner) { random.nextDouble(0.1, 0.9) } + List(inner / 2) { 0.5 }).sorted()
            List(degree + 1) { 0.0 } + breaks + List(degree + 1) { 1.0 }
        }
        val (ku, kv) = knots(degreeU, 3) to knots(degreeV, 2)
        val (nu, nv) = (ku.size - degreeU - 1) to (kv.size - degreeV - 1)
        val net =
            List(nu) { i ->
                List(nv) { j ->
                    Vec3(i * 10.0 + random.nextDouble(-3.0, 3.0), j * 10.0 + random.nextDouble(-3.0, 3.0), random.nextDouble(-5.0, 5.0))
                }
            }
        val weights = if (rational) List(nu) { List(nv) { random.nextDouble(0.5, 2.0) } } else null
        return BSplineSurface(degreeU, degreeV, ku, kv, net, weights)
    }

    private val surfaces = listOf(surface(3, 3, false), surface(3, 2, true), surface(2, 3, true), surface(1, 3, false))

    @Test
    fun eachSpanIsTheSurfaceThere() {
        surfaces.forEach { surface ->
            val patches = surface.spanPatches()
            assertEquals(surface.breaksU.size - 1, patches.map { it.span.fromU }.distinct().size, "one patch a span along u")
            patches.forEach { patch ->
                repeat(SAMPLES) {
                    val u = patch.span.fromU + (patch.span.toU - patch.span.fromU) * random.nextDouble()
                    val v = patch.span.fromV + (patch.span.toV - patch.span.fromV) * random.nextDouble()
                    val off = patch.point(u, v).distanceTo(surface.point(Vec2(u, v)))
                    assertTrue(off <= 1e-9, "the patch is the surface at $u, $v: $off off")
                }
            }
        }
    }

    @Test
    fun theBoundsHoldEverywhereAndAreNotFarAbove() {
        surfaces.forEach { surface ->
            surface.spanPatches().forEach { patch ->
                check(surface, patch, tight = surface.weights == null)
                // Halved, a rational patch's weights vary less across each half, and its bounds come near what it gives.
                val quarters = (1..HALVINGS).fold(listOf(patch)) { pieces, _ ->
                    pieces.flatMap { it.halved(alongU = true).toList() }.flatMap { it.halved(alongU = false).toList() }
                }
                quarters.forEach { check(surface, it, tight = true) }
            }
        }
    }

    private fun check(surface: BSplineSurface, patch: SpanPatch, tight: Boolean) {
        val bounds = patch.bounds(THIRD)
        val most = HashMap<Pair<Int, Int>, Double>()
        val inside = { at: Double, from: Double, to: Double -> from + (to - from) * (STEP + (1 - 2 * STEP) * at) }
        repeat(SAMPLES) {
            val u = inside(random.nextDouble(), patch.span.fromU, patch.span.toU)
            val v = inside(random.nextDouble(), patch.span.fromV, patch.span.toV)
            derivatives(surface, patch, bounds.middle, u, v).forEach { (order, size) ->
                val bound = bounds.of(order.first, order.second)
                assertTrue(size <= bound * (1 + FD) + FD, "order $order at $u, $v: $size over its bound $bound")
                most[order] = maxOf(most[order] ?: 0.0, size)
            }
        }
        // Bounds of the lower orders, which the bend is worked from, are near the most found.
        listOf(0 to 0, 1 to 0, 0 to 1, 2 to 0, 1 to 1, 0 to 2).forEach { order ->
            val found = most.getValue(order)
            if (tight &&
                found > 1e-6
            ) {
                assertTrue(
                    bounds.of(order.first, order.second) <= LOOSE * found,
                    "order $order: ${bounds.of(order.first, order.second)} for $found",
                )
            }
        }
    }

    /** Each derivative's size at [u], [v] up to the third order: the third by differences of the second, the rest exact. */
    private fun derivatives(surface: BSplineSurface, patch: SpanPatch, middle: Vec3, u: Double, v: Double): Map<Pair<Int, Int>, Double> {
        val at = surface.curved(Vec2(u, v))
        val h = (patch.span.toU - patch.span.fromU) * DIFFERENCE
        val k = (patch.span.toV - patch.span.fromV) * DIFFERENCE
        val (up, down) = surface.curved(Vec2(u + h, v)) to surface.curved(Vec2(u - h, v))
        val (right, left) = surface.curved(Vec2(u, v + k)) to surface.curved(Vec2(u, v - k))
        return mapOf(
            (0 to 0) to at.point.distanceTo(middle),
            (1 to 0) to at.du.length,
            (0 to 1) to at.dv.length,
            (2 to 0) to at.duu.length,
            (1 to 1) to at.duv.length,
            (0 to 2) to at.dvv.length,
            (3 to 0) to ((up.duu - down.duu) / (2 * h)).length,
            (2 to 1) to ((right.duu - left.duu) / (2 * k)).length,
            (1 to 2) to ((up.dvv - down.dvv) / (2 * h)).length,
            (0 to 3) to ((right.dvv - left.dvv) / (2 * k)).length,
        )
    }

    private companion object {
        const val SAMPLES = 40

        /** The highest order bounded: how fast a step's bend changes asks the third. */
        const val THIRD = 3

        /** How many times a rational patch is halved each way before its bounds are held to be near. */
        const val HALVINGS = 3

        /** How far in from a span's ends, as a share of it, a point is sampled: a third derivative's differences stay inside. */
        const val STEP = 0.01

        /** The share of a span the third derivatives are differenced over, and the slack that leaves in them. */
        const val DIFFERENCE = 1e-5
        const val FD = 1e-4

        /** How many times the most found a bound of the lower orders may be. */
        val LOOSE = sqrt(1000.0)
    }
}
