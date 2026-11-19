package dittocad.kernel

/**
 * The answer kept for [key], or [make]'s, kept: null among them. `getOrPut` takes a null kept for no answer at all
 * and works it out again at every ask, so a cache of answers that may be null asked a costly "no" over and over (a face
 * move on a large imported part asked each of its B-spline faces whether it was a ball thousands of times).
 */
inline fun <K, V> MutableMap<K, V?>.remembered(key: K, make: () -> V?): V? =
    if (containsKey(key)) get(key) else make().also { put(key, it) }
