package dittocad.kernel.geometry

/**
 * What the last asks of one kind were answered with, by what was asked: two generations of at most [kept] each, an
 * answer asked again from the older kept again. One thread's own ([perThread]): the steps of an edit ask again what
 * the edit left alone. A thread whose work is done for good lets go of all it kept ([forgetLately]); what its asks and
 * answers hold, as a traced curve its knots, is [weigh]ed to count it ([knotsKeptLately]).
 */
internal class Recent<K : Any, V : Any> private constructor(
    private val kept: Int,
    private val weigh: ((K, V) -> Long)?,
    register: Boolean,
) {
    constructor(kept: Int, weigh: ((K, V) -> Long)? = null) : this(kept, weigh, true)

    private var last = Table<K, V>()
    private var next = Table<K, V>()

    init {
        if (register) lately.get() += this
    }

    operator fun get(asked: K): V? = if (next.size == 0 && last.size == 0) {
        null
    } else {
        val hash = asked.hashCode()
        val spread = mixHash(hash)
        next.find(asked, hash, spread) ?: if (last.size == 0) {
            null
        } else {
            last.find(asked, hash, spread)?.also { putHashed(asked, hash, spread, it) }
        }
    }

    operator fun set(asked: K, answer: V) {
        if (kept <= 0) return
        val hash = asked.hashCode()
        putHashed(asked, hash, mixHash(hash), answer)
    }

    private fun putHashed(asked: K, hash: Int, spread: Int, answer: V) {
        if (next.size >= kept) {
            val recycled = last
            recycled.clear()
            last = next
            next = recycled
        }
        next.put(asked, hash, spread, answer)
    }

    /** What its asks and answers hold, by [weigh]. */
    fun held(): Long = weigh?.let { last.weighAll(it) + next.weighAll(it) } ?: 0L

    fun forget() {
        last = Table()
        next = Table()
    }

    companion object {
        // The edit owns the table and lets go of it when the edit ends.
        fun <K : Any, V : Any> forEdit(kept: Int): Recent<K, V> = Recent(kept, null, false)
    }
}

private val recentInitialSlots = Int.SIZE_BITS / 2
private val recentHalfBits = Int.SIZE_BITS / 2
private val emptyHashes = IntArray(0)

private fun mixHash(hash: Int): Int = hash xor (hash ushr recentHalfBits)

/**
 * Flat open-addressed linear-probing table for one [Recent] generation: zero entry-node allocations once grown,
 * zero tombstones (cleared whole on generation swap), and a single hash shared across both generations.
 */
private class Table<K : Any, V : Any> {
    private var keys = ArrayList<K?>(0)
    private var values = ArrayList<V?>(0)
    private var hashes = emptyHashes
    private var mask = 0
    var size = 0
        private set

    fun find(asked: K, hash: Int, spread: Int): V? {
        if (size == 0) return null
        var slot = spread and mask
        var key = keys[slot]
        while (key !== null) {
            if (matches(slot, key, asked, hash)) return values[slot]
            slot = (slot + 1) and mask
            key = keys[slot]
        }
        return null
    }

    fun put(asked: K, hash: Int, spread: Int, answer: V) {
        if (keys.isEmpty()) {
            allocate(recentInitialSlots)
        } else if (size * 2 >= keys.size) {
            grow()
        }
        var slot = spread and mask
        var key = keys[slot]
        while (key !== null && !matches(slot, key, asked, hash)) {
            slot = (slot + 1) and mask
            key = keys[slot]
        }
        if (key === null) {
            keys[slot] = asked
            hashes[slot] = hash
            size++
        }
        values[slot] = answer
    }

    private fun matches(slot: Int, key: K, asked: K, hash: Int): Boolean = hashes[slot] == hash && (key === asked || key == asked)

    fun clear() {
        if (size == 0) return
        for (i in keys.indices) {
            keys[i] = null
            values[i] = null
        }
        size = 0
    }

    fun weighAll(weigh: (K, V) -> Long): Long {
        if (size == 0) return 0L
        var total = 0L
        for (i in keys.indices) {
            val key = keys[i]
            val value = values[i]
            if (key != null && value != null) total += weigh(key, value)
        }
        return total
    }

    private fun allocate(capacity: Int) {
        val nextKeys = ArrayList<K?>(capacity)
        val nextValues = ArrayList<V?>(capacity)
        repeat(capacity) {
            nextKeys.add(null)
            nextValues.add(null)
        }
        keys = nextKeys
        values = nextValues
        hashes = IntArray(capacity)
        mask = capacity - 1
    }

    private fun grow() {
        val oldKeys = keys
        val oldValues = values
        val oldHashes = hashes
        allocate(oldKeys.size * 2)
        for (i in oldKeys.indices) {
            val key = oldKeys[i]
            val value = oldValues[i]
            if (key != null && value != null) {
                val hash = oldHashes[i]
                var slot = mixHash(hash) and mask
                while (keys[slot] !== null) slot = (slot + 1) and mask
                keys[slot] = key
                values[slot] = value
                hashes[slot] = hash
            }
        }
    }
}

/** Each thread's own [Recent]s. */
private val lately = perThread { ArrayList<Recent<*, *>>() }

/**
 * Lets go of all the calling thread kept of what it was asked lately: for a thread whose work is done for good, which
 * would otherwise keep it as long as it lives, idle or not. Four curves a collision search's worker traced, of near three
 * million knots each, were held so through the buggy's rest, over a gigabyte.
 */
fun forgetLately() {
    lately.get().forEach { it.forget() }
    forgetKeptEvaluations()
}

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
