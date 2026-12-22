package dittocad.kernel.geometry

/**
 * What the last asks of one kind were answered with, by what was asked: two generations of at most [kept] each, an
 * answer asked again from the older kept again. One thread's own ([perThread]): the steps of an edit ask again what
 * the edit left alone. A thread whose work is done for good lets go of all it kept ([forgetLately]); what its asks and
 * answers hold, as a traced curve its knots, is [weigh]ed to count it ([knotsKeptLately]).
 */
internal class Recent<K : Any, V : Any>(private val kept: Int, private val weigh: (K, V) -> Long = { _, _ -> 0L }) {
    private var last = LinkedHashMap<K, V>()
    private var next = LinkedHashMap<K, V>()

    init {
        lately.get() += this
    }

    operator fun get(asked: K): V? = next[asked] ?: if (last.isEmpty()) null else last[asked]?.also { set(asked, it) }

    operator fun set(asked: K, answer: V) {
        if (next.size >= kept) {
            val recycled = last
            recycled.clear()
            last = next
            next = recycled
        }
        next[asked] = answer
    }

    /** What its asks and answers hold, by [weigh]. */
    fun held(): Long = (last.entries + next.entries).sumOf { (asked, answer) -> weigh(asked, answer) }

    fun forget() {
        last = LinkedHashMap()
        next = LinkedHashMap()
    }
}

/** Each thread's own [Recent]s. */
private val lately = perThread { ArrayList<Recent<*, *>>() }

/**
 * Lets go of all the calling thread kept of what it was asked lately: for a thread whose work is done for good, which
 * would otherwise keep it as long as it lives, idle or not. Four curves a collision search's worker traced, of near three
 * million knots each, were held so through the buggy's rest, over a gigabyte.
 */
fun forgetLately() = lately.get().forEach { it.forget() }

/** How many knots the curves the calling thread kept of what it was asked lately hold. */
fun knotsKeptLately(): Long = lately.get().sumOf { it.held() }

/** A value of the calling thread's own. */
internal fun interface Own<T> {
    fun get(): T
}

/** Each thread's own value, made by [make] the first time that thread asks. */
internal expect fun <T : Any> perThread(make: () -> T): Own<T>

/** How many knots [curve] holds: a traced curve's, none for one in closed form. */
internal fun knotsHeld(curve: Curve): Long = (curve as? IntersectionCurve)?.trace?.numbers?.count?.toLong() ?: 0L

/** How many knots the curves of [meeting] hold. */
internal fun knotsHeld(meeting: SurfaceIntersection): Long =
    (meeting as? SurfaceIntersection.Curves)?.let { (curves, _, touching) -> (curves + touching).sumOf(::knotsHeld) } ?: 0L
