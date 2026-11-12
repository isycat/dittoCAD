package dittocad.ui

import dittocad.kernel.geometry.Tolerance
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.Nearest
import dittocad.viewport.Reach
import dittocad.viewport.Scene
import dittocad.viewport.nearestBetween
import kotlin.math.abs

/**
 * [shown], what two picks show between them, with the least distance between the two as they are, bounded, drawn too:
 * an edge within its ends and a face within its edges, not the lines and surfaces they lie on. Left out where they
 * touch, or where a distance already shown is that least one.
 */
internal fun withLeast(scene: Scene, a: Pick, b: Pick, shown: List<Annotation>, notation: Notation): List<Annotation> {
    val least = leastBetween(scene, a, b, notation) ?: return shown
    val repeated = shown.any { it is Annotation.Span && abs(it.from.distanceTo(it.to) - least.from.distanceTo(least.to)) <= SAME }
    return if (repeated) shown else shown + least
}

/** The least distance between picks [a] and [b], drawn from one to the other; null where they touch or one is construction. */
internal fun leastBetween(scene: Scene, a: Pick, b: Pick, notation: Notation): Annotation.Span? {
    val found = LastLeast.of(scene, a, b) ?: return null
    if (found.distance <= Tolerance.DEFAULT.linear) return null
    val text = if (found.exact) {
        notation.length(found.distance)
    } else {
        "${notation.length(found.distance)} ± ${notation.length(Session.CHORD_TOLERANCE)}"
    }
    return Annotation.Span(found.from, found.to, null, text)
}

/**
 * The least distance last found, kept as the view redraws: one entry, for the pair of picks on the scene last asked
 * about, replaced by the next. Read and written on the interface thread alone.
 */
private object LastLeast {
    private var last: Pair<Triple<Scene, Pick, Pick>, Nearest?>? = null

    fun of(scene: Scene, a: Pick, b: Pick): Nearest? {
        val key = Triple(scene, a, b)
        last?.takeIf { it.first == key }?.let { return it.second }
        val (one, other) = reachOf(scene, a) to reachOf(scene, b)
        val found = if (one == null || other == null) null else nearestBetween(one, other, Session.CHORD_TOLERANCE)
        last = key to found
        return found
    }
}

private fun reachOf(scene: Scene, pick: Pick): Reach? = when (pick) {
    is Pick.OnFace -> Reach.OfFace(pick.key.face, scene.meshOf(pick.key))
    is Pick.OnEdge -> Reach.OfEdge(pick.key.edge)
    is Pick.OnVertex -> Reach.Point(pick.key.vertex.position)
    is Pick.OnDatum -> null
}

// Two distances this near, in millimetres, are one.
private const val SAME = 1e-6
