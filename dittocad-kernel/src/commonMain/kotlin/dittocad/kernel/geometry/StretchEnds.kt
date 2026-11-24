package dittocad.kernel.geometry

/**
 * The ends of [stretches], each kept once in order, and the place of each stretch's ends among them: stretches that
 * meet share the end where one stops and the next starts at the same parameter. Patches over two such sets of
 * stretches ask the surface once at each pair of ends, read by place, with no key made for each corner.
 */
internal class StretchEnds(stretches: List<Pair<Double, Double>>) {
    private val ends = DoubleArray(stretches.size * 2)

    /** How many ends the stretches have, those shared counted once. */
    val count: Int

    /** The place among the ends of where each stretch starts. */
    val from = IntArray(stretches.size)

    /** The place among the ends of where each stretch stops. */
    val to = IntArray(stretches.size)

    init {
        var kept = 0
        fun place(end: Double): Int {
            if (kept == 0 || ends[kept - 1].compareTo(end) != 0) ends[kept++] = end
            return kept - 1
        }
        stretches.forEachIndexed { k, (low, high) ->
            from[k] = place(low)
            to[k] = place(high)
        }
        count = kept
    }

    /** The [k]-th end. */
    operator fun get(k: Int): Double = ends[k]
}
