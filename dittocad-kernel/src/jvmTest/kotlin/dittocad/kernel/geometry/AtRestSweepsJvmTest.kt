package dittocad.kernel.geometry

import dittocad.kernel.Alone
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * What is listed to be let go at rest is listed from every thread a read runs on at once, and the list is swept of what
 * is gone as it grows: each listing costs the sweeps a few looks however many threads list at once. Sweeps racing each
 * other looked at the whole list again for nearly every listing, and slowed opening a file on a machine of many
 * processors. Counted in the looks, never timed.
 */
@Alone
class AtRestSweepsJvmTest {
    private class Kept : Forgettable {
        override val inUse: Boolean get() = false

        override fun forget() = Unit
    }

    @Test
    fun listingFromManyThreadsAtOnceCostsTheSweepsAFewLooksEach() {
        AtRest.forgetAllBut(emptySet())
        val threads = Runtime.getRuntime().availableProcessors() * THREADS_PER_PROCESSOR
        val held = List(threads) { ArrayList<Kept>() }
        val before = AtRest.sweptOver
        val pool = Executors.newFixedThreadPool(threads)
        held.forEach { kept ->
            pool.execute {
                repeat(EACH) { at ->
                    val one = Kept()
                    // Every other one is held to the end, the rest let go at once, as a read's own come and go.
                    if (at % 2 == 0) kept += one
                    AtRest.list(one)
                }
            }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(1, TimeUnit.MINUTES), "every thread listed all it had")
        val listed = threads * EACH
        val looks = AtRest.sweptOver - before
        println("$threads threads listed $listed; the sweeps looked $looks times")
        assertTrue(held.sumOf { it.size } == listed / 2, "half of them held to the end")
        assertTrue(looks <= LOOKS_EACH * listed, "the sweeps looked $looks times over $listed listed")
        AtRest.forgetAllBut(emptySet())
    }

    private companion object {
        const val THREADS_PER_PROCESSOR = 4
        const val EACH = 20_000

        /** Looks a listing costs the sweeps at most: one when listed, one or two more as the list doubles. */
        const val LOOKS_EACH = 4
    }
}
