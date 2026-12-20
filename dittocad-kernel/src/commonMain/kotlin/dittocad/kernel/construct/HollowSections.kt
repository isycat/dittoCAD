package dittocad.kernel.construct

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import kotlin.math.abs

// Crossing a wall from outside adds its orientation. Only intervals of positive winding remain after thin walls collapse.
internal class HollowSections(private val tolerance: Tolerance) {
    private val error = tolerance.linear
    private val centre = RadialLine(0.0, 0.0)

    fun loops(runs: List<WallRun>): List<List<Vec2>>? {
        val starts = runs.groupBy { it.low }
        val ends = runs.groupBy { it.high }
        val tips = runs.mapNotNull { run ->
            if (run.line.slope == 0.0) return@mapNotNull null
            run.line.meeting(centre).takeIf { it > run.low && it < run.high }
        }
        val levels = (starts.keys + ends.keys + tips).sorted()
        val active = mutableSetOf<WallRun>()
        val all = mutableListOf<Outline>()
        var previous = emptyList<Outline>()
        levels.zipWithNext().forEach { (low, high) ->
            ends[low]?.forEach { active.remove(it) }
            starts[low]?.forEach { active.add(it) }
            if (high - low <= error) return@forEach
            val next = bands(active, low, high)?.let { follow(previous, it, low, high) } ?: return null
            all += next.filter { it.fresh }
            previous = next
        }
        return all.map { it.vertices() ?: return null }.takeIf { it.isNotEmpty() }
    }

    private fun bands(active: Set<WallRun>, low: Double, high: Double): List<Band>? {
        val middle = (low + high) / 2
        val walls = active.filter { it.line.at(middle) > 0.0 }.sortedByDescending { it.line.at(middle) }
        val bands = mutableListOf<Band>()
        var count = 0
        var enter: RadialLine? = null
        var last: RadialLine? = null
        for (wall in walls) {
            val edge = wall.line
            if (last != null && (last.at(low) < edge.at(low) - error || last.at(high) < edge.at(high) - error)) return null
            count += if (wall.outer) 1 else -1
            if (count > 0 && enter == null) enter = edge
            if (count <= 0 && enter != null) {
                bands += Band(edge, enter)
                enter = null
            }
            last = edge
        }
        if (enter != null) bands += Band(centre, enter)
        return bands
    }

    private class Band(val inside: RadialLine, val outside: RadialLine)

    // Each run continues into at most one interval above and below it.
    private fun follow(previous: List<Outline>, bands: List<Band>, low: Double, high: Double): List<Outline>? {
        var index = 0
        val joined = mutableSetOf<Outline>()
        return bands.map { band ->
            val outside = band.outside.at(low)
            val inside = band.inside.at(low)
            while (index < previous.size && previous[index].min >= outside - error) index++
            val before = previous.getOrNull(index)?.takeIf { it.max > inside + error }
            val overlapsNext = previous.getOrNull(index + 1)?.let { it.max > inside + error } == true
            if (before != null && (!joined.add(before) || overlapsNext)) return null
            (before ?: Outline()).also { it.extend(band, low, high) }
        }
    }

    private inner class Outline {
        private val right = mutableListOf<Vec2>()
        private val left = mutableListOf<Vec2>()
        val min: Double get() = left.last().x
        val max: Double get() = right.last().x
        val fresh: Boolean get() = right.size == 2

        fun extend(band: Band, low: Double, high: Double) {
            for (height in listOf(low, high)) {
                right += Vec2(maxOf(0.0, band.outside.at(height)), height)
                left += Vec2(maxOf(0.0, band.inside.at(height)), height)
            }
        }

        fun vertices(): List<Vec2>? {
            val path = mutableListOf<Vec2>()
            for (p in right + left.asReversed()) {
                if (path.isEmpty() || path.last().distanceTo(p) > error) path += p
            }
            if (path.first().distanceTo(path.last()) <= error) path.removeAt(path.lastIndex)
            return path.filterIndexed { i, p ->
                val u = p - path[(i + path.lastIndex) % path.size]
                val v = path[(i + 1) % path.size] - p
                abs(u cross v) > tolerance.angular * u.length * v.length
            }.takeIf { it.size > 2 }
        }
    }
}
