package dittocad.kernel.geometry

/**
 * The pieces a seed search of a B-spline surface weighed ([BSplineSurface] nearestSeed), in the order it weighed them:
 * each piece, how far the point lies outside its box, its cover, how far its nearest of the spread lies (or no nearer
 * than the ceiling it was weighed to) and that ceiling. Kept as numbers in one array a thread reuses: a collision search
 * weighs tens of millions.
 */
internal class SeedsWeighed {
    private var numbers = DoubleArray(STRIDE * AT_FIRST)

    var size = 0
        private set

    fun clear() {
        size = 0
    }

    fun add(piece: Int, gap: Double, cover: Double, least: Double, ceiling: Double) {
        if ((size + 1) * STRIDE > numbers.size) numbers = numbers.copyOf(numbers.size * 2)
        val at = size * STRIDE
        numbers[at] = piece.toDouble()
        numbers[at + GAP] = gap
        numbers[at + COVER] = cover
        numbers[at + LEAST] = least
        numbers[at + CEILING] = ceiling
        size++
    }

    fun piece(k: Int): Int = numbers[k * STRIDE].toInt()

    fun gap(k: Int): Double = numbers[k * STRIDE + GAP]

    fun cover(k: Int): Double = numbers[k * STRIDE + COVER]

    fun least(k: Int): Double = numbers[k * STRIDE + LEAST]

    fun ceiling(k: Int): Double = numbers[k * STRIDE + CEILING]

    private companion object {
        const val GAP = 1
        const val COVER = 2
        const val LEAST = 3
        const val CEILING = 4
        const val STRIDE = 5
        const val AT_FIRST = 64
    }
}

/** The pieces each thread's last seed search weighed. */
internal val seedsWeighed = perThread { SeedsWeighed() }

/**
 * A distance within which the surface has no point of the point sought: the least, over the pieces whose boxes come
 * within [nearest] of it, of how far each piece's nearest of the spread lies less its cover. A piece whose box lies
 * further off lies further than the nearest whole. Each is taken from what [weighed] holds, and a piece weighed only
 * to a ceiling is weighed again ([relook], to the ceiling given) where it might yet lower the distance. Which pieces a
 * search weighs, and the ceilings they are weighed to, follow the order the tree is gone through in, and the least
 * over every piece weighed was as much a matter of that order as of the surface: this is the same whatever the order
 * (decision 13).
 */
internal fun clearOf(nearest: Double, weighed: SeedsWeighed, relook: (piece: Int, ceiling: Double) -> Double): Double {
    var clear = Double.POSITIVE_INFINITY
    for (k in 0 until weighed.size) {
        if (weighed.gap(k) <= nearest && weighed.least(k) < weighed.ceiling(k)) clear = minOf(clear, weighed.least(k) - weighed.cover(k))
    }
    for (k in 0 until weighed.size) {
        val cover = weighed.cover(k)
        if (weighed.gap(k) > nearest || weighed.least(k) < weighed.ceiling(k) || weighed.ceiling(k) - cover >= clear) continue
        val ceiling = clear + cover
        val least = relook(weighed.piece(k), ceiling)
        if (least < ceiling) clear = minOf(clear, least - cover)
    }
    return clear
}
