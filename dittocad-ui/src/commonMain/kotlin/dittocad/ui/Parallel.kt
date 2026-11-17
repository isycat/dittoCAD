package dittocad.ui

import dittocad.kernel.Tasks

/**
 * [each] of [items], in their order, worked out at once on as many processors as the platform offers, where it offers
 * more than one; one after another elsewhere. [each] must keep to its own item.
 */
internal expect fun <T, R> inParallel(items: List<T>, each: (T) -> R): List<R>

/** Whether [inParallel] has more than one processor to work on. */
internal expect val SEVERAL_PROCESSORS: Boolean

/** Work that shares nothing, each piece worked out as [inParallel] works out its items: the engine reads a part's files so. */
internal object SideBySide : Tasks {
    override val sideBySide: Boolean get() = SEVERAL_PROCESSORS

    override fun <T> all(work: List<() -> T>): List<T> = inParallel(work) { it() }
}
