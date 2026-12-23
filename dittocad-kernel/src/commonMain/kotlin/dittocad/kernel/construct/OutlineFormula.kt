package dittocad.kernel.construct

import dittocad.kernel.math.Vec2

/**
 * A flat outline written from the sides of its own edges: the region left of each edge as it is walked, and those
 * regions taken together where the outline turns left, either of them where it turns right. Any outline that does not
 * cross itself is written so with each edge's side used where it stands, so a region bounded by other surfaces through
 * the same edges, as the faces beside a flat face carried on, is put together the same way.
 */
internal sealed interface OutlineFormula {
    /** The side of the edge numbered [edge]. */
    data class Side(val edge: Int) : OutlineFormula

    /** What lies within every one of [parts]. */
    data class All(val parts: List<OutlineFormula>) : OutlineFormula

    /** What lies within any of [parts]. */
    data class Any(val parts: List<OutlineFormula>) : OutlineFormula

    /** The formula of what lies outside this one's region, written from the same sides turned about. */
    fun turned(): OutlineFormula = when (this) {
        is Side -> this
        is All -> Any(parts.map { it.turned() })
        is Any -> All(parts.map { it.turned() })
    }

    companion object {
        /**
         * The formula of the outline through [points] in turn and back to the first, walked with its inside on the left;
         * the stretch from each point to the next is of the edge [edgeOf] numbers there, one edge maybe in several
         * stretches, as a curved one walked through points along it.
         */
        fun of(points: List<Vec2>, edgeOf: List<Int>): OutlineFormula {
            val count = points.size
            // Fewer than a triangle's corners turn nowhere.
            if (count <= 2) return All(edgeOf.distinct().map(::Side))
            // The outline's leftmost and rightmost corners both stand on its hull: between them it is two chains.
            val left = points.indices.minWith(compareBy({ points[it].x }, { points[it].y }))
            val right = points.indices.maxWith(compareBy({ points[it].x }, { points[it].y }))
            fun stretches(from: Int, to: Int) = generateSequence(from) { (it + 1) % count }.takeWhile { it != to }.toList()
            val walk = Walk(points, edgeOf)
            return All(listOf(walk.chain(stretches(left, right)), walk.chain(stretches(right, left))))
        }
    }

    private class Walk(private val points: List<Vec2>, private val edgeOf: List<Int>) {
        private fun from(stretch: Int) = points[stretch]

        private fun to(stretch: Int) = points[(stretch + 1) % points.size]

        /**
         * The formula of the chain of [stretches], its first and last run on without end. It parts at a corner that
         * stands on the hull of the whole chain so run on: the two chains it parts into, each run on through that
         * corner, cross neither themselves nor each other again.
         */
        fun chain(stretches: List<Int>): OutlineFormula {
            if (stretches.size == 1 || stretches.all { edgeOf[it] == edgeOf[stretches.first()] }) return Side(edgeOf[stretches.first()])
            val first = stretches.first()
            val last = stretches.last()
            // Run on without end, the first stretch is seen from every corner back along its own way, the last on along its.
            val far = listOf(from(first) - to(first), to(last) - from(last)).map(::wayOf)
            val all = stretches.map(::from) + to(last)
            val corners = (1 until stretches.size).filter { edgeOf[stretches[it]] != edgeOf[stretches[it - 1]] }
            val middle = stretches.size / 2
            val at = corners.filter { onHull(from(stretches[it]), all, far) }.minByOrNull { kotlin.math.abs(it - middle) }
                ?: corners.minBy { kotlin.math.abs(it - middle) }
            val before = stretches[at - 1]
            val after = stretches[at]
            val turnsLeft = (to(before) - from(before)).cross(to(after) - from(after)) >= 0.0
            val parts = listOf(chain(stretches.subList(0, at)), chain(stretches.subList(at, stretches.size)))
            return if (turnsLeft) All(parts) else Any(parts)
        }

        private fun wayOf(way: Vec2) = kotlin.math.atan2(way.y, way.x)

        /**
         * Whether [point] stands on the hull of [all] and of what lies without end the ways [far]: all of it lies to
         * one side of some line through it.
         */
        private fun onHull(point: Vec2, all: List<Vec2>, far: List<Double>): Boolean {
            val ways = (all.map { it - point }.filter { it.length > 0.0 }.map(::wayOf) + far).sorted()
            if (ways.size < 2) return true
            val gaps = ways.zipWithNext { a, b -> b - a } + (ways.first() + 2 * kotlin.math.PI - ways.last())
            return gaps.max() >= kotlin.math.PI
        }
    }
}
