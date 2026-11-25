package dittocad.code.kotlin

import dittocad.code.Checked
import dittocad.code.units.Quantity
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * kotl's library is shared by the front ends of one thread, never between threads: the engine's and the window's run
 * scripts at once, each on its thread's library, and give what one thread alone gives. A front end handed to another
 * thread compiles there again rather than run what another thread's library made.
 */
class ScriptLibraryThreadsTest {
    private val sources = (1..12).map { "val s by param($it.mm)\nval n = if (w > 3.mm) 2 else 1\nvolume(\"b\", box(s * n, w, s))" }
    private val model = mapOf("w" to Quantity.length(5.0))

    private fun alone(): List<Checked<*>> = KotlinScripts().let { scripts -> sources.map { scripts.run(it, model) } }

    @Test
    fun frontEndsOnSeveralThreadsAtOnceGiveWhatOneThreadGives() {
        val expected = alone()
        assertTrue(expected.all { it is Checked.Accepted }, "$expected")
        val pool = Executors.newFixedThreadPool(4)
        try {
            val runs = (1..8).map { pool.submit(Callable { (1..5).flatMap { alone() } }) }
            runs.forEach { run -> assertEquals((1..5).flatMap { expected }, run.get()) }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun aFrontEndHandedToAnotherThreadCompilesThereAgain() {
        val scripts = KotlinScripts()
        val here = sources.map { scripts.run(it, model) }
        val compiled = scripts.compilations
        val pool = Executors.newSingleThreadExecutor()
        try {
            val there = pool.submit(Callable { sources.map { scripts.run(it, model) } }).get()
            assertEquals(here, there)
            assertTrue(scripts.compilations > compiled, "another thread's library ran this thread's compilations")
        } finally {
            pool.shutdownNow()
        }
    }
}
