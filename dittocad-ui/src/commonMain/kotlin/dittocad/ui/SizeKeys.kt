package dittocad.ui

/** [sizes] each with a key of its own: where several share one, as two sizes one number drives, the second on numbered. */
internal fun keyedApart(sizes: List<DrivenSize>): List<DrivenSize> =
    if (sizes.size < 2) sizes else sizes.zip(keysApart(sizes.map { it.key })) { size, key -> size.keyed(key) }

/** [keys] each made one of its own: where several are the same, the second on numbered. */
internal fun keysApart(keys: List<String>): List<String> {
    val seen = HashMap<String, Int>()
    return keys.map { key ->
        val count = (seen[key] ?: 0) + 1
        seen[key] = count
        if (count == 1) key else "$key $count"
    }
}

/** This size told apart from others by [key]. */
internal fun DrivenSize.keyed(key: String): DrivenSize =
    if (key == this.key) this else DrivenSize(label, expression, annotation, measured, move, dimension, drive, key, stands, negated, half)
