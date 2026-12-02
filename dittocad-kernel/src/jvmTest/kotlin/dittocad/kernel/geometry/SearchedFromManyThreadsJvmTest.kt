package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.threadRidge
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * One B-spline surface searched and evaluated from many threads at once, as a placed part's surfaces are read through
 * its solid's: each thread finds what one thread alone finds, to the last bit, and the work counted on the surface and
 * its curves is all the threads did, none of it lost. Nothing a search keeps on the surface is shared unguarded.
 */
@Alone
class SearchedFromManyThreadsJvmTest {
    private fun flank(): BSplineSurface = threadRidge().faces.first { it.name.toString().contains("under") }.surface as BSplineSurface

    private fun <T> onThreads(work: (Int) -> T): List<T> {
        val pool = Executors.newFixedThreadPool(THREADS)
        val start = CyclicBarrier(THREADS)
        try {
            return (0 until THREADS).map { at -> pool.submit(Callable { start.await().let { work(at) } }) }.map { it.get() }
        } finally {
            pool.shutdown()
        }
    }

    // Points about the flank, off it either side by a little, spread over its parameters.
    private fun pointsAbout(surface: BSplineSurface): List<Vec3> {
        val (u, v) = surface.knotsU.first() to surface.knotsV.first()
        val (spanU, spanV) = surface.knotsU.last() - u to surface.knotsV.last() - v
        return (0 until SIDE).flatMap { i ->
            (0 until SIDE).map { j ->
                val uv = Vec2(u + spanU * (i + 0.5) / SIDE, v + spanV * (j + 0.5) / SIDE)
                surface.point(uv) + surface.normal(uv) * (OFF * (if ((i + j) % 2 == 0) 1 else -1))
            }
        }
    }

    @Test
    fun manyThreadsFindWhatOneFinds() {
        val alone = flank()
        val points = pointsAbout(alone)
        val found = points.map(alone::parameters)
        val shared = flank()
        val each = onThreads { at -> points.indices.map { (it + at * SIDE) % points.size }.associateWith { shared.parameters(points[it]) } }
        each.forEach { answers ->
            answers.forEach { (at, uv) ->
                assertEquals(found[at].x.toRawBits() to found[at].y.toRawBits(), uv.x.toRawBits() to uv.y.toRawBits(), "at ${points[at]}")
            }
        }
    }

    @Test
    fun theWorkCountedIsAllTheThreadsDid() {
        val surface = flank()
        val curve = BSplineCurve(3, List(4) { 0.0 } + List(4) { 1.0 }, List(4) { Vec3(it.toDouble(), it * it * 0.5, 0.0) })
        val (u, spanU) = surface.knotsU.first() to surface.knotsU.last() - surface.knotsU.first()
        val (v, spanV) = surface.knotsV.first() to surface.knotsV.last() - surface.knotsV.first()
        val (t, spanT) = curve.knots.first() to curve.knots.last() - curve.knots.first()
        // Each thread at points of its own, none asked twice running: each asks the surface and the curve once more.
        val ask = { at: Int, k: Int -> (k * THREADS + at + 0.5) / (THREADS * EACH) }
        val (surfaceBefore, curveBefore) = surface.evaluations to curve.evaluations
        onThreads { at ->
            repeat(EACH) { k ->
                surface.point(Vec2(u + spanU * ask(at, k), v + spanV * (1.0 - ask(at, k))))
                curve.point(t + spanT * ask(at, k))
            }
        }
        assertEquals(THREADS.toLong() * EACH, surface.evaluations - surfaceBefore, "surface evaluations counted")
        assertEquals(THREADS.toLong() * EACH, curve.evaluations - curveBefore, "curve evaluations counted")
    }

    @Test
    fun branchesKeptWhereSurfacesMeetAreKeptWholeFromManyThreads() {
        val surface = flank()
        val others = List(THREADS) { Plane(dittocad.kernel.math.Frame(Vec3(0.0, 0.0, it.toDouble()), Vec3.X, Vec3.Y)) }
        val line = { k: Int -> Line(Vec3(0.0, 0.0, k.toDouble()), Vec3.X) }
        onThreads { at ->
            val with = setOf<Surface>(surface, others[at % 2])
            repeat(EACH / 100) { k ->
                surface.met.add(with, line(k), KEPT)
                surface.met.of(with).forEach { it.point(0.0) }
            }
        }
        (0 until 2).forEach { at ->
            val kept = surface.met.of(setOf(surface, others[at]))
            assertTrue(kept.size == KEPT, "the last $KEPT kept: ${kept.size}")
        }
    }

    private companion object {
        const val THREADS = 16
        const val SIDE = 12
        const val OFF = 0.05
        const val EACH = 20_000
        const val KEPT = 4
    }
}
