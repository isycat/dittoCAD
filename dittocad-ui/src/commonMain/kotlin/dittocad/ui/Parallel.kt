package dittocad.ui

import dittocad.kernel.Tasks

/**
 * [each] of [items], in their order, worked out at once on as many processors as the platform offers, where it offers
 * more than one; one after another elsewhere. [each] must keep to its own item.
 */
internal expect fun <T, R> inParallel(items: List<T>, each: (T) -> R): List<R>

/** Whether [inParallel] has more than one processor to work on. */
internal expect val SEVERAL_PROCESSORS: Boolean

/** How many processors the platform offers work: one where it runs everything on one thread. */
internal expect val PROCESSORS: Int

/**
 * Pieces of work each started on its worker's own thread ([start]), the k-th worker's always on the same thread, where
 * the platform has threads and [aside] says to use them; else each worked out as it is started. A worker's own things
 * are then never touched by two threads at once, nor kept by another thread among what it keeps of its own lately.
 */
internal expect class Started<R>(aside: Boolean) {
    /** Starts [work] for the [worker]-th, which asks nothing else till its result is taken ([next]). */
    fun start(worker: Int, work: () -> R)

    /** The next result to come and its worker, waited for: in the order started where each is worked out at once. */
    fun next(): Pair<Int, R>
}

/**
 * Pieces of work shared out among [width] side by side for the [worker]-th of a [Started]: the first on the asking
 * thread, the k-th always on a thread of its own kept for that worker and that piece, where the platform has threads;
 * else one after another. What each piece's thread keeps of its own lately is then only ever of that worker's things.
 */
internal expect fun alongside(worker: Int, width: Int): Tasks

/** Work that shares nothing, each piece worked out as [inParallel] works out its items: the engine reads a part's files so. */
internal object SideBySide : Tasks {
    override val sideBySide: Boolean get() = SEVERAL_PROCESSORS

    override fun <T> all(work: List<() -> T>): List<T> = inParallel(work) { it() }
}

/**
 * The pieces each step the engine makes shares the traces of its Booleans among ([sharingTraces]), as many as the
 * platform has processors: a blend's cut meets hundreds of pairs of faces.
 */
internal val featureTraces: Tasks by lazy { alongside(FEATURE_TRACES, PROCESSORS) }

// The worker the engine's own steps share their traces as: the collision search's workers count up from 0.
private const val FEATURE_TRACES = -1
