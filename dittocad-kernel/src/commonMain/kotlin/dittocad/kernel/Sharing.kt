package dittocad.kernel

/** The tasks the Booleans run on the current thread share their traces among ([sharingTraces]): null where none were given. */
internal expect fun ambientTraces(): Tasks?

internal expect fun setAmbientTraces(tasks: Tasks?)

/**
 * [block], with every Boolean it runs on this thread sharing the traces of the surfaces it meets among these tasks'
 * pieces, each on its own copies of the surfaces: the result is the one worked out one after another. A Boolean run
 * on another thread, a piece's among them, runs its traces one after another.
 */
fun <T> Tasks.sharingTraces(block: () -> T): T {
    val before = ambientTraces()
    setAmbientTraces(this)
    try {
        return block()
    } finally {
        setAmbientTraces(before)
    }
}
