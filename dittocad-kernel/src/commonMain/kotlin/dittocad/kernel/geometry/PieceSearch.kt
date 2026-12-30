package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3

/** A smooth piece of a spline surface: a stretch between creases it turns at along u and one along v. */
internal data class SmoothPiece(val u: Int, val v: Int)

/** How one piece of a spline surface is searched for the point nearest another. */
internal interface PieceNearest {
    /** How far from [p] the surface's point at [uv] lies. */
    fun gapAt(uv: Vec2, p: Vec3): Double

    /** The parameters of the point of [piece] nearest [p], found from [u] and [v]. */
    fun within(piece: SmoothPiece, p: Vec3, u: Double, v: Double): Vec2
}

/**
 * The [stretches] of [basis] between [creases], where a search for a nearest keeps within each, and whether the surface
 * comes to rest at the least and at the most of the basis ([restsAt]).
 */
internal class SearchStretches(private val basis: Basis, creases: List<Double>, restsAt: () -> Pair<Boolean, Boolean>) {
    val stretches = Stretches(listOf(basis.from) + creases + basis.to)
    val from = basis.from
    val to = basis.to
    val reach = basis.reach
    private val rests by lazy(restsAt)

    fun near(t: Double): IntRange = stretches.near(t, reach)

    fun reaches(t: Double): Boolean = basis.reaches(t)

    fun atStart(t: Double): Boolean = t - from <= reach

    fun atEnd(t: Double): Boolean = to - t <= reach

    /** The end across a closed seam from the end [t] is; any other [t] as it is. */
    fun acrossSeam(t: Double): Double = when (t) {
        from -> to
        to -> from
        else -> t
    }

    /**
     * Where a search of stretch [i] for a nearest starts instead of at [t]: a step of the spread in from a side the surface
     * rests along, as a curve rests at an end ([BSplineCurve.parameter]), its slope across the side nothing; a search
     * begun on such a side has nothing to lead it off. A side closed to a point rests too, and is left the same way.
     */
    fun offRest(i: Int, t: Double): Double = stretches.held(i, offRest(t, from, to, reach, rests))

    /** The stretch on from [i] over the end of it [t] lies at, over the seam too where the surface is [closed]; or null. */
    fun beside(i: Int, t: Double, closed: Boolean): Int? = when (t) {
        stretches.start(i) -> (i - 1).takeIf { i > 0 } ?: stretches.lastIndex.takeIf { closed }
        stretches.end(i) -> (i + 1).takeIf { i < stretches.lastIndex } ?: 0.takeIf { closed }
        else -> null
    }
}

/**
 * The search of a spline surface for the point nearest another, from piece to piece [alongU] and [alongV], each searched as
 * [nearest] does. [seamTurns] says whether a surface closed in u ([closedU]) turns at its seam.
 */
internal class PieceSearch(
    val alongU: SearchStretches,
    val alongV: SearchStretches,
    private val closedU: Boolean,
    private val seamTurns: () -> Boolean,
    private val nearest: PieceNearest,
) {
    /**
     * The parameters of the point nearest [p] searched for from [start] within its smooth piece, and within its
     * neighbours if a crease or the seam of a surface closed in u is near.
     */
    fun from(p: Vec3, start: Vec2): Vec2 = from(p, start.x, start.y)

    /** As [from], taking the start parameters as numbers so hot loops make no [Vec2]. */
    fun from(p: Vec3, startU: Double, startV: Double): Vec2 {
        // A surface smooth throughout, as most of a file's are, has one piece to search: no lists made for it.
        // Across a smooth closed seam, settled() wraps automatically whenever a search reaches the seam; only a creased
        // seam needs an upfront search from the opposite side.
        val atSeam = alongU.atStart(startU) || alongU.atEnd(startU)
        val creasedSeam = closedU && seamTurns() && atSeam
        val alone = alongU.stretches.size == 1 && alongV.stretches.size == 1 && !creasedSeam
        if (alone && alongU.reaches(startU) && alongV.reaches(startV)) {
            val u = alongU.offRest(WHOLE.u, startU.coerceIn(alongU.from, alongU.to))
            val v = alongV.offRest(WHOLE.v, startV.coerceIn(alongV.from, alongV.to))
            return settled(p, WHOLE, nearest.within(WHOLE, p, u, v), MAX_HOPS)
        }
        val across = when {
            !creasedSeam -> null
            alongU.atStart(startU) -> alongU.stretches.lastIndex
            else -> 0
        }
        return nearestAcross(p, startU, startV, across)
    }

    private fun nearestAcross(p: Vec3, startU: Double, startV: Double, across: Int?): Vec2 {
        val nearU = alongU.near(startU)
        val nearV = alongV.near(startV)
        var best: Vec2? = null
        var gap = Double.POSITIVE_INFINITY
        val last = if (across == null) nearU.last else nearU.last + 1
        for (index in nearU.first..last) {
            val opposite = index > nearU.last
            val i = if (opposite) requireNotNull(across) else index
            val u = when {
                !opposite -> alongU.stretches.held(i, startU)
                alongU.atStart(startU) -> alongU.to
                else -> alongU.from
            }
            for (j in nearV) {
                val piece = SmoothPiece(i, j)
                val v = alongV.stretches.held(j, startV)
                val found = settled(p, piece, nearest.within(piece, p, alongU.offRest(i, u), alongV.offRest(j, v)), MAX_HOPS)
                if (nearU.first == last && nearV.first == nearV.last) return found
                val distance = nearest.gapAt(found, p)
                if (best == null || distance.compareTo(gap) < 0) {
                    best = found
                    gap = distance
                }
            }
        }
        return checkNotNull(best)
    }

    private tailrec fun settled(p: Vec3, piece: SmoothPiece, uv: Vec2, hops: Int): Vec2 {
        if (hops <= 0) return uv
        val acrossU = alongU.beside(piece.u, uv.x, closedU)?.let { piece.copy(u = it) }
        val acrossV = alongV.beside(piece.v, uv.y, false)?.let { piece.copy(v = it) }
        if (acrossU == null && acrossV == null) return uv
        val gap = nearest.gapAt(uv, p)
        val fromU = acrossU?.let { nearest.within(it, p, alongU.acrossSeam(uv.x), uv.y) }
        val fromV = acrossV?.let { nearest.within(it, p, uv.x, uv.y) }
        val takeU = fromU != null && (fromV == null || nearest.gapAt(fromU, p).compareTo(nearest.gapAt(fromV, p)) <= 0)
        val next = if (takeU) checkNotNull(acrossU) else checkNotNull(acrossV)
        val found = if (takeU) checkNotNull(fromU) else checkNotNull(fromV)
        if (!nearer(nearest.gapAt(found, p), gap)) return uv
        return settled(p, next, found, hops - 1)
    }

    private companion object {
        /** As many pieces as a search may go on into: more than any point's nearest lies beyond. */
        const val MAX_HOPS = 8

        /** The one piece of a surface smooth throughout. */
        val WHOLE = SmoothPiece(0, 0)
    }
}
