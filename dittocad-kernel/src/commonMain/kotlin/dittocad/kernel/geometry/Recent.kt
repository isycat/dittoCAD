package dittocad.kernel.geometry

/**
 * What the last asks of one kind were answered with, by what was asked: two generations of at most [kept] each, an
 * answer asked again from the older kept again. One thread's own ([perThread]): the steps of an edit ask again what
 * the edit left alone.
 */
internal class Recent<K : Any, V : Any>(private val kept: Int) {
    private var last = HashMap<K, V>()
    private var next = HashMap<K, V>()

    operator fun get(asked: K): V? = next[asked] ?: last[asked]?.also { set(asked, it) }

    operator fun set(asked: K, answer: V) {
        if (next.size >= kept) {
            last = next
            next = HashMap()
        }
        next[asked] = answer
    }
}

/** A value of the calling thread's own. */
internal fun interface Own<T> {
    fun get(): T
}

/** Each thread's own value, made by [make] the first time that thread asks. */
internal expect fun <T : Any> perThread(make: () -> T): Own<T>
