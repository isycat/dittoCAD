package dittocad.model.document

import dittocad.model.evaluation.edited

/**
 * Places in a list by key, as [base] numbered them, with the places [gone] (in [base]'s numbering, in order) taken out
 * of the list since: each place after a gone one is one sooner, worked out as it is asked for, so a place taken out
 * renumbers none of the others (change isolation). Listed whole only where every entry is asked for.
 */
internal class Renumbered<K>(val base: Map<K, Int>, private val gone: IntArray) : AbstractMap<K, Int>() {
    override val size: Int get() = base.size

    override fun containsKey(key: K): Boolean = base.containsKey(key)

    override fun get(key: K): Int? = base[key]?.let { it - gone.before(it) }

    override val entries: Set<Map.Entry<K, Int>> get() = base.mapValues { (_, at) -> at - gone.before(at) }.entries

    /** These places with [key]'s taken out of the list: those after it each one sooner. */
    fun without(key: K): Renumbered<K> = base[key]?.let { Renumbered(base.edited(mapOf(key to null)), gone.with(it)) } ?: this

    /** These places with [key] put at [place], after every other: numbered past every place [base] has, gone ones too. */
    fun with(key: K, place: Int): Renumbered<K> = Renumbered(base.edited(mapOf(key to place + gone.size)), gone)
}

// Taking a part out leaves the surviving parts in the same relative order.
internal fun <K> Map<K, Int>.stablePlaces(): Map<K, Int> = (this as? Renumbered<K>)?.base ?: this

/** Places in a list by key with [key]'s taken out of the list, those after it each one sooner: renumbered as they are asked for. */
internal fun <K> Map<K, Int>.withoutPlace(key: K): Map<K, Int> = (this as? Renumbered<K> ?: Renumbered(this, IntArray(0))).without(key)

/** Places in a list by key with [key] put at [place], after every other. */
internal fun <K> Map<K, Int>.withPlace(key: K, place: Int): Map<K, Int> =
    (this as? Renumbered<K>)?.with(key, place) ?: edited(mapOf(key to place))

/**
 * Each key's places in a list, as [base] numbered them, with the places [gone] (in [base]'s numbering, in order) taken
 * out of the list since, as [Renumbered] keeps one place each: the joints by part, with a part's joints taken away.
 */
internal class RenumberedLists<K>(private val base: Map<K, List<Int>>, private val gone: IntArray) : AbstractMap<K, List<Int>>() {
    override val size: Int get() = base.size

    override fun containsKey(key: K): Boolean = base.containsKey(key)

    override fun get(key: K): List<Int>? = base[key]?.let { places -> if (gone.isEmpty()) places else places.map { it - gone.before(it) } }

    override val entries: Set<Map.Entry<K, List<Int>>> get() = base.keys.associateWith { getValue(it) }.entries

    /**
     * These places with [key]'s taken out of the list, and from each of [others]' lists, those after them each one
     * sooner as many places as went before them.
     */
    fun without(key: K, others: Collection<K>): RenumberedLists<K> {
        val places = base[key] ?: return this
        val taken = places.toCollection(LinkedHashSet())
        val changes = LinkedHashMap<K, List<Int>?>()
        changes[key] = null
        for (other in others) {
            if (other !=
                key
            ) {
                base[other]?.let { list -> changes[other] = list.filterNot { it in taken }.ifEmpty { null } }
            }
        }
        return RenumberedLists(base.edited(changes), places.fold(gone) { all, at -> all.with(at) })
    }

    /** These places with [added], each key's places put after every other, by their places in the list as it now is. */
    fun with(added: Map<K, List<Int>>): RenumberedLists<K> =
        RenumberedLists(base.edited(added.mapValues { (key, places) -> base[key].orEmpty() + places.map { it + gone.size } }), gone)
}

/** Each key's places in a list with [key]'s taken out, from [others]' lists too, those after them each sooner. */
internal fun <K> Map<K, List<Int>>.withoutPlaces(key: K, others: Collection<K>): Map<K, List<Int>> =
    (this as? RenumberedLists<K> ?: RenumberedLists(this, IntArray(0))).without(key, others)

/** Each key's places in a list with [added]'s put after every other, by their places in the list as it now is. */
internal fun <K> Map<K, List<Int>>.withPlaces(added: Map<K, List<Int>>): Map<K, List<Int>> =
    (this as? RenumberedLists<K>)?.with(added) ?: edited(added.mapValues { (key, places) -> this[key].orEmpty() + places })

/** How many of these places, in order, come before [place]. */
internal fun IntArray.before(place: Int): Int {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) ushr 1
        if (this[middle] < place) low = middle + 1 else high = middle
    }
    return low
}

/** Whether these places, in order, hold [place]. */
internal fun IntArray.holds(place: Int): Boolean = before(place).let { it < size && this[it] == place }

/** These places, in order, with [place] among them. */
internal fun IntArray.with(place: Int): IntArray {
    val at = before(place)
    return IntArray(size + 1) {
        if (it < at) {
            this[it]
        } else if (it == at) {
            place
        } else {
            this[it - 1]
        }
    }
}

/**
 * The number, as places were numbered before these places (in order) were taken out, of what stands at [place] now:
 * one later for each taken out before it.
 */
internal fun IntArray.numberOf(place: Int): Int {
    var number = place
    for (taken in this) if (taken <= number) number++ else break
    return number
}
