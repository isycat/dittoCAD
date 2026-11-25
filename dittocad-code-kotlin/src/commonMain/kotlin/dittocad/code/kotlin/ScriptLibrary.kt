package dittocad.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.Interpreter
import com.sunnychung.lib.multiplatform.kotlite.model.ExecutionEnvironment
import com.sunnychung.lib.multiplatform.kotlite.model.ExecutionLimits
import com.sunnychung.lib.multiplatform.kotlite.stdlib.CollectionsLibModule
import com.sunnychung.lib.multiplatform.kotlite.stdlib.CoreLibModule
import com.sunnychung.lib.multiplatform.kotlite.stdlib.RangeLibModule
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * kotl's library for scripts, set up and its built-ins analysed once: its core, collections and ranges modules and the
 * modelling API, which acts on the run in [slot], and the interpreter scripts made from it run on, [runner]. Setting it
 * up is most of the first script's cost (on the sample model, most of what opening it took), so it is never done for
 * each document or each front end: every front end on a thread shares that thread's ([here]). Nothing of it is ever
 * shared between threads, as kotl's analysis keeps caches in it; a thread runs one script at a time.
 */
internal class ScriptLibrary(limits: ExecutionLimits) {
    val slot = RunSlot()

    val environment: ExecutionEnvironment = ExecutionEnvironment(limits = limits).apply {
        install(CoreLibModule())
        install(CollectionsLibModule())
        install(RangeLibModule())
        install(ModellingModule(slot))
        // kotl analyses the library's built-ins at a program's first environment: here, once, rather than at a script's.
        forProgram()
    }

    /** The interpreter every script made from this library runs on, one at a time: it registers the library once. */
    var runner: Interpreter? = null

    init {
        @OptIn(ExperimentalAtomicApi::class)
        setUps.incrementAndFetch()
    }

    companion object {
        @OptIn(ExperimentalAtomicApi::class)
        private val setUps = AtomicInt(0)

        /** How many libraries have been set up in this process: one per thread that ran scripts, never one per document. */
        @OptIn(ExperimentalAtomicApi::class)
        val setUp: Int get() = setUps.load()

        private val onThread = PerThread { ScriptLibrary(KotlinScripts.DEFAULT_LIMITS) }

        /** This thread's library, of [KotlinScripts.DEFAULT_LIMITS], set up at its first use on the thread. */
        fun here(): ScriptLibrary = onThread.get()
    }
}

/** One [T] for each thread that asks, made by [make] at its first [get] there. */
internal expect class PerThread<T : Any>(make: () -> T) {
    fun get(): T
}
