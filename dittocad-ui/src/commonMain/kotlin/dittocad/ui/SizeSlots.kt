package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera

/**
 * How the sizes on the model are seen: through [camera], in an image [size] pixels, with whether a point is [visible]
 * and what a size at a point would be drawn [over]; a label written past a handle's tip stands [labelPixels] beyond it.
 */
internal class SizeView(
    val camera: Camera,
    val size: Pair<Int, Int> = 0 to 0,
    val visible: (Vec3) -> Boolean = { true },
    val over: (Vec3) -> Over = { Over.AIR },
    val labelPixels: Float = 0f,
)

/**
 * What only the view decides, of what was found once for what is selected and made: where each size goes, chosen from
 * its places for each [SizeView]. Whatever does not follow the view is worked out before one is made, never inside it.
 */
internal fun interface ByView<out T> {
    fun at(view: SizeView): T
}

/** [value], the same whichever way the view looks. */
internal fun <T> unturned(value: T): ByView<T> = ByView { value }

/**
 * What [transform] makes of this for each view: made again only where this gives another answer, so a size that stays
 * where it was as the view turns is the same size, made once.
 */
internal fun <T, R> ByView<T>.map(transform: (T) -> R): ByView<R> = Mapped(this, transform)

private class Mapped<T, R>(private val by: ByView<T>, private val transform: (T) -> R) : ByView<R> {
    private var last: Pair<T, R>? = null

    override fun at(view: SizeView): R {
        val given = by.at(view)
        return last?.takeIf { it.first === given }?.second ?: transform(given).also { last = given to it }
    }
}

/** What [transform] makes of this and [other] for each view, made again only where either gives another answer. */
internal fun <A, B, R> ByView<A>.together(other: ByView<B>, transform: (A, B) -> R): ByView<R> = Paired(this, other, transform)

private class Paired<A, B, R>(private val one: ByView<A>, private val other: ByView<B>, private val transform: (A, B) -> R) : ByView<R> {
    private var last: Triple<A, B, R>? = null

    override fun at(view: SizeView): R {
        val (a, b) = one.at(view) to other.at(view)
        return last?.takeIf { it.first === a && it.second === b }?.third ?: transform(a, b).also { last = Triple(a, b, it) }
    }
}

/** Each of these for a view, those that show: the same list where each is the same as for the last view. */
internal fun <T : Any> List<ByView<T?>>.each(): ByView<List<T>> = if (isEmpty()) unturned(emptyList()) else Each(this)

private class Each<T : Any>(private val items: List<ByView<T?>>) : ByView<List<T>> {
    private val answers = MutableList<T?>(items.size) { null }
    private val given = MutableList<T?>(items.size) { null }
    private var last: List<T>? = null

    override fun at(view: SizeView): List<T> {
        items.forEachIndexed { index, item -> answers[index] = item.at(view) }
        last?.takeIf { answers.indices.all { answers[it] === given[it] } }?.let { return it }
        answers.indices.forEach { given[it] = answers[it] }
        return answers.filterNotNull().also { last = it }
    }
}

/** All of these for a view, one list after another: the same list where each gives the same list as for the last view. */
internal fun <T> List<ByView<List<T>>>.all(): ByView<List<T>> = when (size) {
    0 -> unturned(emptyList())
    1 -> single()
    else -> All(this)
}

private class All<T>(private val lists: List<ByView<List<T>>>) : ByView<List<T>> {
    private val answers = MutableList<List<T>?>(lists.size) { null }
    private val given = MutableList<List<T>?>(lists.size) { null }
    private var last: List<T>? = null

    override fun at(view: SizeView): List<T> {
        lists.forEachIndexed { index, list -> answers[index] = list.at(view) }
        last?.takeIf { answers.indices.all { answers[it] === given[it] } }?.let { return it }
        answers.indices.forEach { given[it] = answers[it] }
        return answers.flatMap { it.orEmpty() }.also { last = it }
    }
}

/** This, the same list as for the last view where it holds the same things, so what is made of it is not made again. */
internal fun <T> ByView<List<T>>.steady(): ByView<List<T>> = Steady(this)

private class Steady<T>(private val by: ByView<List<T>>) : ByView<List<T>> {
    private var last: List<T>? = null

    override fun at(view: SizeView): List<T> {
        val now = by.at(view)
        val before = last
        if (before != null && before.size == now.size && now.indices.all { now[it] === before[it] }) return before
        return now.also { last = it }
    }
}

/** This, worked out once for each view however often it is asked for it, as several sizes ask after one face's. */
internal fun <T> ByView<T>.once(): ByView<T> = LastView(this)

private class LastView<T>(private val by: ByView<T>) : ByView<T> {
    private var last: Pair<SizeView, T>? = null

    override fun at(view: SizeView): T = last?.takeIf { it.first === view }?.second ?: by.at(view).also { last = view to it }
}

/**
 * What was answered for each place of a size, a null answer as well as any other, as one of the few places a size has
 * is chosen again and again while the view turns. At most [most] are kept: past that, all are let go.
 */
internal class Answers<K, V : Any>(private val most: Int = MOST_ANSWERS) {
    private val kept = HashMap<K, V?>()

    inline fun of(key: K, answer: () -> V?): V? = if (key in this) get(key) else answer().also { put(key, it) }

    operator fun contains(key: K): Boolean = key in kept

    fun get(key: K): V? = kept[key]

    fun put(key: K, value: V?) {
        if (kept.size >= most) kept.clear()
        kept[key] = value
    }
}

// More places than a size has: a view that makes a new place each time it turns lets them go, never keeps them all.
private const val MOST_ANSWERS = 256
