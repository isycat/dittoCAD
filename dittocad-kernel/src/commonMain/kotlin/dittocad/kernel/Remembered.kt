package dittocad.kernel

/**
 * The answer kept for [key], or [make]'s, kept: null among them. `getOrPut` takes a null kept for no answer at all
 * and works it out again at every ask, so a cache of answers that may be null asked a costly "no" over and over (a face
 * move on a large imported part asked each of its B-spline faces whether it was a ball thousands of times).
 */
inline fun <K, V> MutableMap<K, V?>.remembered(key: K, make: () -> V?): V? =
    if (containsKey(key)) get(key) else make().also { put(key, it) }

/**
 * The last few answers kept, each with what it was worked out among: asked again among the same, it is the answer kept;
 * asked among others, it is worked out anew and kept, the oldest let go past [most]. Read by any thread: two asking at
 * once may both work one out.
 */
class KeptAmong<V>(private val most: Int = KEPT_AMONG) {
    @kotlin.concurrent.Volatile
    private var kept: List<Pair<Any, V>> = emptyList()

    fun of(among: Any, make: () -> V): V {
        // A null answer is kept as any other: taken for none, a costly "no" would be worked out at every ask.
        val known = kept.firstOrNull { it.first == among }
        return if (known != null) known.second else make().also { kept = (listOf(among to it) + kept).take(most) }
    }

    /** The answer kept among [among], or null where none is: nothing is worked out. */
    fun kept(among: Any): V? = kept.firstOrNull { it.first == among }?.second
}

/** How many answers a [KeptAmong] keeps: a face is looked at for fillets of two kinds, each among its neighbours. */
private const val KEPT_AMONG = 2
