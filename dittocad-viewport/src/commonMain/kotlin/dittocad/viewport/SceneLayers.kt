package dittocad.viewport

/** Places in a list, in order: one asked after by halving, boxing none. */
class Places internal constructor(private val sorted: IntArray) {
    val size: Int get() = sorted.size

    /** The place that is [index]th of these. */
    operator fun get(index: Int): Int = sorted[index]

    operator fun contains(place: Int): Boolean {
        var low = 0
        var high = sorted.size - 1
        while (low <= high) {
            val middle = (low + high) / 2
            when {
                sorted[middle] < place -> low = middle + 1
                sorted[middle] > place -> high = middle - 1
                else -> return true
            }
        }
        return false
    }

    /** Hands [each] every place here that is not in [others]. */
    inline fun eachNotIn(others: Places?, each: (Int) -> Unit) {
        for (index in 0 until size) this[index].let { if (others == null || it !in others) each(it) }
    }

    companion object {
        val NONE = Places(IntArray(0))
    }
}

/**
 * Bodies as an edit leaves them: those of [base], found before it and the same at every step of it, but at the places
 * [gone], and those [come], each at its place among them all ([comeAt], in order). What is found of [base] once serves
 * every scene laid out over it, so a step asks only after the bodies it drew anew, however many others there are.
 */
class SceneLayers internal constructor(val base: SceneBodies, val gone: Places, val come: List<SceneBody>, val comeAt: Places) {
    companion object {
        /** [bodies] all found once, none drawn in place of another's. */
        fun whole(bodies: SceneBodies) = SceneLayers(bodies, Places.NONE, emptyList(), Places.NONE)

        /** [bodies] all drawn anew, over none. */
        fun anew(bodies: List<SceneBody>) = SceneLayers(SceneBodies.NONE, Places.NONE, bodies, Places(IntArray(bodies.size) { it }))
    }
}

/**
 * Hands [each] what is found near a ray or the pointer in both of a scene's layers in the scene's order: the entries
 * [base], in order, whose places are [baseAt], and the entries [come], whose are [comeAt], the ones as [each]'s first
 * told by true.
 */
inline fun inPlaceOrder(
    base: IntArray,
    baseAt: (Int) -> Int,
    come: IntArray,
    comeAt: (Int) -> Int,
    each: (ofBase: Boolean, entry: Int) -> Unit,
) {
    var next = 0
    for (entry in base) {
        while (next < come.size && comeAt(come[next]) < baseAt(entry)) each(false, come[next++])
        each(true, entry)
    }
    while (next < come.size) each(false, come[next++])
}

/**
 * The bodies these draw otherwise than [earlier] drew them at their places, found for what an edit drew anew and
 * never by going through either: null where they were not found over the same bodies ([layers]), or do not draw as
 * many of the same ids.
 */
fun SceneBodies.anewSince(earlier: SceneBodies): List<SceneBody>? {
    val (now, was) = layers to earlier.layers
    if (now.base !== was.base || bodies.size != earlier.bodies.size) return null
    val anew = ArrayList<SceneBody>(now.come.size)
    if (now.come.indices.any { earlier.bodies[now.comeAt[it]].id != now.come[it].id }) return null
    now.come.forEachIndexed { index, body ->
        val before = earlier.bodies[now.comeAt[index]]
        if (before !== body) anew += body
    }
    // Those drawn in place of others' before, and no more.
    was.comeAt.eachNotIn(now.comeAt) { anew += bodies[it] }
    return anew
}

/** The first body of id [id] among these; null where none is. */
fun SceneBodies.body(id: String): SceneBody? = firstPlaceOf(id)?.let(bodies::get)
