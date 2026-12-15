package dittocad.model.document

import dittocad.model.evaluation.edited

/**
 * Where a document's patterns stand and where each copy stands in its pattern, found once for a list of patterns and
 * carried on as parts are taken away ([Document.removingPart]): a copy taken out of its pattern, or a pattern of a part
 * taken away gone, renumbers nothing else, each place worked out as it is asked for (change isolation). Patterns are
 * numbered as they stood when this was found, those gone since in [gone], in order; each copy is the first pattern's
 * it is in.
 */
internal class PatternIndex private constructor(
    private val patternOf: Map<PartId, Int>,
    private val copyAt: Map<Int, Map<PartId, Int>>,
    private val sourcesOf: Map<PartId, List<Int>>,
    private val gone: IntArray,
    // How many copies there are in the patterns not gone: [patternOf]'s, less those of patterns gone.
    val copies: Int,
    // Whether no copy is in two patterns, or twice in one: then each copy's place is its own.
    val alone: Boolean,
) {
    // A pattern's place among the patterns, by its number; null where it is gone.
    private fun placeOf(number: Int): Int? = if (gone.holds(number)) null else number - gone.before(number)

    /** Whether [part] is a copy in a pattern not gone. */
    fun holds(part: PartId): Boolean = patternOf[part]?.let(::placeOf) != null

    /** The place among the patterns of the pattern [part] is a copy in. */
    fun patternPlace(part: PartId): Int? = patternOf[part]?.let(::placeOf)

    /** Where [part] stands among its pattern's copies. */
    fun copyPlace(part: PartId): Int? = patternOf[part]?.let { copyAt[it]?.get(part) }

    /** The places among the patterns of those [part] is a source of. */
    fun sourcePlaces(part: PartId): List<Int> = sourcesOf[part].orEmpty().mapNotNull(::placeOf)

    /** The copies of the patterns not gone, each read as it is asked for. */
    fun copyParts(): Set<PartId> = patternOf.keys.filterTo(LinkedHashSet(), ::holds)

    /** These with copy [part] taken out of its pattern, those after it there one sooner. */
    fun withoutCopy(part: PartId): PatternIndex {
        val number = patternOf[part] ?: return this
        val places = copyAt[number] ?: return this
        return PatternIndex(
            patternOf.edited(mapOf(part to null)),
            copyAt.edited(mapOf(number to places.withoutPlace(part))),
            sourcesOf,
            gone,
            copies - 1,
            alone,
        )
    }

    /** These with the pattern at [place] gone, its copies [count] of them, those after it one sooner. */
    fun withoutPattern(place: Int, count: Int): PatternIndex =
        PatternIndex(patternOf, copyAt, sourcesOf, gone.with(gone.numberOf(place)), copies - count, alone)

    companion object {
        fun of(patterns: List<PartPattern>): PatternIndex {
            val patternOf = LinkedHashMap<PartId, Int>()
            val copyAt = LinkedHashMap<Int, Map<PartId, Int>>()
            val sourcesOf = LinkedHashMap<PartId, MutableList<Int>>()
            var copies = 0
            var alone = true
            patterns.forEachIndexed { number, pattern ->
                val places = LinkedHashMap<PartId, Int>()
                pattern.copies.forEachIndexed { at, copy ->
                    if (patternOf.containsKey(copy.part)) alone = false else patternOf[copy.part] = number
                    places[copy.part] = at
                    copies++
                }
                copyAt[number] = places
                pattern.sources.forEach { sourcesOf.getOrPut(it, ::ArrayList) += number }
            }
            return PatternIndex(patternOf, copyAt, sourcesOf, IntArray(0), copies, alone && patternOf.size == copies)
        }
    }
}

/** Each copy's pattern, the first it is in, read from [index] over [patterns] as it is asked for: never every copy's found again. */
internal class PatternsByCopy(private val patterns: List<PartPattern>, private val index: PatternIndex) :
    AbstractMap<PartId, PartPattern>() {
    override val size: Int get() = index.copies

    override fun containsKey(key: PartId): Boolean = index.holds(key)

    override fun get(key: PartId): PartPattern? = index.patternPlace(key)?.let(patterns::get)

    override val keys: Set<PartId> get() = index.copyParts()

    override val entries: Set<Map.Entry<PartId, PartPattern>> get() = keys.associateWith { getValue(it) }.entries
}
