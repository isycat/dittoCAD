package dittocad.ui

import dittocad.kernel.geometry.Tolerance
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.PathReference
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import kotlin.math.abs

/**
 * The path the curves of [sketch] make: those that bound, lines and arcs meeting end to end, or its one circle where it
 * has only circles; null where it has none.
 */
fun Session.pathIn(sketch: FeatureId): PathReference? {
    val curves = sketchOf(this, sketch)?.curves.orEmpty().filterNot { it.construction }
    val path = curves.filterNot { it is SketchCurve.Circle }.ifEmpty { curves.take(1) }
    return path.takeIf { it.isNotEmpty() }?.let { PathReference(sketch, it.map(SketchCurve::id)) }
}

/**
 * The path a sweep of [profile]'s regions runs along at first: the curves of another sketch, the first with an end on
 * the plane [profile] is drawn on, where a path can start, else the first with curves; null where no other sketch has
 * any. The sweep's inspector chooses another.
 */
fun Session.pathFor(profile: FeatureId): PathReference? {
    val others = part.features.filter { it.id != profile && it.definition is SketchFeature }.mapNotNull { pathIn(it.id) }
    val plane = evaluation.sketches[profile]?.frame ?: return others.firstOrNull()
    return others.firstOrNull { path ->
        val solved = evaluation.sketches[path.sketch] ?: return@firstOrNull false
        val drawn = sketchOf(this, path.sketch)?.curves.orEmpty().filter { it.id in path.curves }
        drawn.flatMap(::endsOf).mapNotNull(solved.geometry.points::get).any { end ->
            val at = lifted(solved.frame, end)
            abs((at - plane.origin) dot plane.z) <= Tolerance.DEFAULT.linear * maxOf(1.0, at.distanceTo(plane.origin))
        }
    } ?: others.firstOrNull()
}

/** Where [curve] starts and ends: a line's or an arc's ends; a circle has none. */
private fun endsOf(curve: SketchCurve) = when (curve) {
    is SketchCurve.Line -> listOf(curve.start, curve.end)
    is SketchCurve.Arc -> listOf(curve.start, curve.end)
    is SketchCurve.Circle -> emptyList()
}
