package dittocad.ui

/**
 * [each] of [items], in their order, worked out at once on as many processors as the platform offers, where it offers
 * more than one; one after another elsewhere. [each] must keep to its own item.
 */
internal expect fun <T, R> inParallel(items: List<T>, each: (T) -> R): List<R>
