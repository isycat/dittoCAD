package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.evaluation.isMirrorImage
import dittocad.model.evaluation.sourceOf
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * How far opening a document has come, all its [parts] to make together, each an equal share of one bar and its own
 * meshed volume by volume: it goes from empty to full once however many parts mesh at once, never starting again for
 * each, and is full only once the last is meshed, though each part's volumes are known only as it begins.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class OpenCount(private val parts: Int) {
    private val meshed = AtomicInt(0)
    private val volumes = AtomicInt(0)
    private val begun = AtomicInt(0)

    // The parts' worth meshed so far, a part whole for one: a double's bits, added to as each volume is meshed.
    private val worth = AtomicLong(0.0.toRawBits())

    /** How far it has come now. */
    val now: Loading get() = loadingOf(meshed.load())

    /** A part to mesh [count] volumes: what counts each one meshed. */
    fun part(count: Int): () -> Loading {
        volumes.addAndFetch(count)
        begun.addAndFetch(1)
        if (count == 0) add(1.0)
        return {
            add(1.0 / count)
            loadingOf(meshed.addAndFetch(1))
        }
    }

    private fun add(more: Double) {
        while (true) {
            val was = worth.load()
            if (worth.compareAndSet(was, (Double.fromBits(was) + more).toRawBits())) return
        }
    }

    // Once every part has begun, all the volumes are known: the bar fills by them, as its words count them. Before,
    // each part is an equal share, its volumes meshed of its own, and how many there are in all is not said.
    private fun loadingOf(done: Int): Loading {
        val of = volumes.load().takeIf { it > 0 && begun.load() >= parts }
        val share = of?.let { done.toDouble() / it } ?: (Double.fromBits(worth.load()) / maxOf(parts, begun.load(), 1))
        return Loading(done, of, share.toFloat().coerceIn(0f, 1f))
    }
}

/** The parts of [this] an opening makes, each meshed as its own: those made as their features make them, and mirror images. */
internal fun Document.partsMade(): Int = madeAsFeatures().size + parts.count { isMirrorImage(it.id) }

/** The parts of [this] made as their features make them: neither linked instances nor mirror images, each source once. */
internal fun Document.madeAsFeatures(): List<IndexedValue<Part>> {
    val shownAsMade = parts.filterNot { isMirrorImage(it.id) }.mapTo(HashSet()) { sourceOf(it.id) }
    return parts.withIndex().filter { it.value.link == null && it.value.id in shownAsMade }
}

/** What counts each of [count] volumes meshed on the bar while the document opens; nothing once it has opened. */
internal fun Session.countsMeshing(count: Int): () -> Unit {
    val part = openCount?.takeIf { loading != null }?.part(count) ?: return {}
    if (count > 0) loading = openCount?.now
    // A count come after the document opened never shows the bar again.
    return { if (loading != null) loading = part() }
}
