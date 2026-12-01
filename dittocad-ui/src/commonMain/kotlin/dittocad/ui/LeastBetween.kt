package dittocad.ui

import dittocad.kernel.geometry.Tolerance
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.DatumGeometry
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.Nearest
import dittocad.viewport.Reach
import dittocad.viewport.Scene
import dittocad.viewport.drawnAt
import dittocad.viewport.nearestBetween
import dittocad.viewport.placementOf
import kotlin.math.abs

/**
 * [shown], what two picks show between them, with the least distance between the two as they are, bounded, drawn too:
 * an edge within its ends and a face within its edges, not the lines and surfaces they lie on. Left out where they
 * touch, or where a distance already shown is that least one.
 */
internal fun withLeast(
    scene: Scene,
    a: Pick,
    b: Pick,
    shown: List<Annotation>,
    notation: Notation,
    datums: Map<FeatureId, DatumGeometry> = emptyMap(),
): List<Annotation> {
    val least = leastBetween(scene, a, b, notation, datums) ?: return shown
    val repeated = shown.any { it is Annotation.Span && abs(it.from.distanceTo(it.to) - least.from.distanceTo(least.to)) <= SAME }
    return if (repeated) shown else shown + least
}

/**
 * The least distance between picks [a] and [b], drawn from one to the other: construction geometry as [datums] places
 * it, a line or plane without end, a ray from its point; null where they touch.
 */
internal fun leastBetween(
    scene: Scene,
    a: Pick,
    b: Pick,
    notation: Notation,
    datums: Map<FeatureId, DatumGeometry> = emptyMap(),
): Annotation.Span? {
    val found = LastLeast.of(scene, a, b, datums) ?: return null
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
    private var last: Pair<List<Any>, Nearest?>? = null

    fun of(scene: Scene, a: Pick, b: Pick, datums: Map<FeatureId, DatumGeometry>): Nearest? {
        val key = listOf(scene, a, b, datums)
        last?.takeIf { it.first == key }?.let { return it.second }
        val (one, other) = reachOf(scene, a, datums) to reachOf(scene, b, datums)
        val found = if (one == null || other == null) null else nearestBetween(one, other, Session.CHORD_TOLERANCE)
        last = key to found
        return found
    }
}

private fun reachOf(scene: Scene, pick: Pick, datums: Map<FeatureId, DatumGeometry>): Reach? = when (pick) {
    // A face, an edge or a corner of a placed volume, read through where it is placed.
    is Pick.OnFace -> Reach.placed(Reach.OfFace(pick.key.face, scene.meshOf(pick.key)), scene.placementOf(pick.key.body))
    is Pick.OnEdge -> Reach.placed(Reach.OfEdge(pick.key.edge), scene.placementOf(pick.key.body))
    is Pick.OnVertex -> Reach.Point(scene.drawnAt(pick.key.body, pick.key.vertex.position))
    is Pick.OnDatum -> when (val datum = datums[pick.feature]) {
        is DatumGeometry.Point -> Reach.Point(datum.at)
        is DatumGeometry.Line -> Reach.OfLine(datum.origin, datum.direction, datum.ray)
        is DatumGeometry.Plane -> Reach.OfPlane(datum.frame.origin, datum.frame.z)
        null -> null
    }
}

// Two distances this near, in millimetres, are one.
private const val SAME = 1e-6
