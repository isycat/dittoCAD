package dittocad.kernel.construct

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.abs

/**
 * [groups] with those of one radius that run along the same inside corner's fillet of [body] tighter than them taken
 * as one: as foot rounds at both ends of an upright round smaller than they are. Each eases down to that round's size
 * as it runs on into it, and the round is made again with them ([dittocad.kernel.blend.Blends.fillet]): put back one
 * after the other, the later would have to take off a round the earlier has already eased into.
 */
internal fun onTighter(groups: List<List<Round>>, body: Body, tolerance: Tolerance): List<List<Round>> {
    val tighter = LinkedHashMap<FaceName, Double?>()
    val under = groups.map { group ->
        val radius = group.first().radius
        val inside = { side: FaceName -> RoundReading.roundOf(body, side, tolerance)?.takeUnless { it.arc.convex }?.radius }
        group.flatMap { it.sides.first + it.sides.second }.filterTo(LinkedHashSet()) { side ->
            (tighter.getOrPut(side) { inside(side) } ?: Double.POSITIVE_INFINITY) < radius - tolerance.linear
        }
    }
    val joined = groups.indices.fold(emptyList<List<Int>>()) { made, i ->
        val (with, others) = made.partition { group ->
            group.any { j ->
                abs(groups[j].first().radius - groups[i].first().radius) <= tolerance.linear && under[j].any { it in under[i] }
            }
        }
        others + listOf(with.flatten() + i)
    }
    return joined.map { group -> group.flatMap { groups[it] } }
}
