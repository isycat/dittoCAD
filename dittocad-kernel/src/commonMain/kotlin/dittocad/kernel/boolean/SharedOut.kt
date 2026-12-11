package dittocad.kernel.boolean

import dittocad.kernel.Tasks
import dittocad.kernel.diagnostics.ambientGoing
import dittocad.kernel.diagnostics.handedOn
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * What [work] gives for each of [asks], in their order, shared out among [split]'s pieces: each piece, numbered from
 * the first, takes the next ask left. Each answer is the value or the fault raised on the way; null for an ask after
 * one whose answer [ends] the work, or that faulted, as the asks are taken in turn: no piece takes one after it. Each
 * piece asks what the calling thread asks of whether the work is still wanted.
 */
@OptIn(ExperimentalAtomicApi::class)
internal fun <A, R> sharedOut(split: Tasks, asks: List<A>, ends: (R) -> Boolean, work: (A, Int) -> R): List<Result<R>?> {
    val taken = AtomicInt(0)
    // The first ask whose answer ends the work, as far as any piece has come.
    val last = AtomicInt(asks.size)
    val going = ambientGoing()
    val pieces = split.all(
        List(minOf(split.width, asks.size)) { piece ->
            {
                handedOn(going) {
                    generateSequence { taken.fetchAndAdd(1).takeIf { it < last.load() } }.map { index ->
                        val answer = runCatching { work(asks[index], piece) }
                        if (answer.fold(ends) { true }) lowered(last, index)
                        index to answer
                    }.toList()
                }
            }
        },
    )
    val found = pieces.flatten().toMap()
    return asks.indices.map { found[it] }
}

/** [last] lowered to [index] where that is less. */
@OptIn(ExperimentalAtomicApi::class)
private fun lowered(last: AtomicInt, index: Int) {
    while (true) {
        val now = last.load()
        if (index >= now || last.compareAndSet(now, index)) return
    }
}
