package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Framed
import dittocad.kernel.geometry.KeptEvaluations
import dittocad.kernel.geometry.Recent
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Isolated allocation and concurrency tests for [KeptEvaluations] and [Recent]: both must allocate zero bytes per
 * steady-state lookup/insert (no per-surface `KeptEvaluation` thrashing and no `LinkedHashMap.Entry` churn) and stay
 * completely isolated across threads.
 */
@Alone
class HotCachesWorkJvmTest {
    private val threadBean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    private fun allocatedBytes(): Long = threadBean.getThreadAllocatedBytes(Thread.currentThread().id)

    private fun patch(): BSplineSurface {
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0, 1.0)
        val n = knots.size - 4
        val net = List(n) { i -> List(n) { j -> Vec3(i * 2.0, j * 2.0, sin(i * 0.7) * cos(j * 0.6)) } }
        return BSplineSurface(3, 3, knots, knots, net)
    }

    @Test
    fun keptEvaluationsAllocatesNothingAcrossManySurfacesAndStaysThreadIsolated() {
        forgetLately()
        val holders = Array(64) { KeptEvaluations() }
        repeat(300) {
            for (i in holders.indices) {
                val u = (i + 1) * 0.01
                holders[i].keeping(u, u)[Framed.POINT] = u
                assertNotNull(holders[i].held(u, u))
            }
        }
        val before = allocatedBytes()
        var hits = 0
        repeat(200) {
            for (i in holders.indices) {
                val u = (i + 1) * 0.01
                holders[i].keeping(u, u)[Framed.POINT] = u
                if (holders[i].held(u, u) !== null) hits++
            }
        }
        val bytes = allocatedBytes() - before
        assertEquals(200 * holders.size, hits)
        assertEquals(0L, bytes, "KeptEvaluations.keeping/held should allocate zero bytes, got $bytes")

        // Concurrent threads hitting one shared BSplineSurface each get full cache hits without contention.
        val shared = patch()
        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        val start = CyclicBarrier(threads)
        try {
            val expected = (0 until threads).map { at ->
                val uv = Vec2((at + 1.0) / (threads + 1.0), (threads - at.toDouble()) / (threads + 1.0))
                uv to (shared.point(uv) to shared.normal(uv))
            }
            val beforeEvals = shared.evaluations
            val results = (0 until threads).map { at ->
                pool.submit(
                    Callable {
                        start.await()
                        val (uv, _) = expected[at]
                        var p = Vec3.ZERO
                        var n = Vec3.ZERO
                        repeat(500) {
                            p = shared.point(uv)
                            n = shared.normal(uv)
                        }
                        p to n
                    },
                )
            }.map { it.get() }
            expected.forEachIndexed { at, (_, want) ->
                assertEquals(want.first, results[at].first)
                assertEquals(want.second, results[at].second)
            }
            // Each of the 8 threads evaluates its own (u, v) once (not 500 times under contention).
            assertTrue(
                shared.evaluations - beforeEvals <= threads.toLong(),
                "expected at most $threads evaluations across $threads threads, got ${shared.evaluations - beforeEvals}",
            )
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun recentAllocatesNothingPerSetAndGetAfterWarmup() {
        forgetLately()
        val cache = Recent<String, String>(kept = 128)
        val keys = Array(512) { "k$it" }
        val values = Array(512) { "v$it" }
        // Warm up both generations so internal arrays reach steady state and C2 compiles both paths.
        repeat(60) {
            for (i in keys.indices) {
                cache[keys[i]] = values[i]
                assertEquals(values[i], cache[keys[i]])
            }
        }
        val before = allocatedBytes()
        var hits = 0
        repeat(20) {
            for (i in keys.indices) {
                cache[keys[i]] = values[i]
                if (cache[keys[i]] === values[i]) hits++
            }
        }
        val bytes = allocatedBytes() - before
        assertEquals(20 * keys.size, hits)
        assertEquals(0L, bytes, "Recent.set/get should allocate zero bytes after warmup, got $bytes")
    }
}
