package dittocad.ui

import dittocad.model.document.FeatureId
import dittocad.model.document.Link
import dittocad.model.document.Part
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.childSketches
import dittocad.model.evaluation.linksOf
import dittocad.model.evaluation.unlinking

/** The sketches [sketch] is part of, those beside it in the one it is part of, and those in it, all the way down. */
internal fun relatedSketches(session: Session, sketch: FeatureId): List<FeatureId> {
    val part = session.part
    val ancestors = generateSequence(sketchOf(session, sketch)?.parent) { sketchOf(session, it)?.parent }.toList()
    fun below(id: FeatureId): List<FeatureId> = part.childSketches(id).flatMap { listOf(it) + below(it) }
    val besides = ancestors.firstOrNull()?.let { part.childSketches(it) }.orEmpty().filter { it != sketch }
    return (ancestors + besides.flatMap { listOf(it) + below(it) } + below(sketch)).distinct()
}

/**
 * The part with every sweep of [sketch] whose regions a split of [curves] would tear between the two sketches frozen
 * where it is, as Unlink freezes it, so it stays whole: a region bounded both by curves that go and by curves that stay
 * is in neither sketch after. A sweep of regions all going or all staying follows its curves.
 */
fun Part.keepingTorn(sketch: FeatureId, curves: Set<SketchCurveId>, evaluation: Evaluation): Part {
    val drawn = (featureOrNull(sketch)?.definition as? SketchFeature)?.sketch ?: return this
    val going = curves.map { it.value }.toSet() + drawn.curves.filter { it.id in curves }.flatMap(SketchCurve::points).map { it.value }
    val staying = drawn.curves.filterNot {
        it.id in curves
    }.flatMap { listOf(it.id.value) + it.points.map(SketchPointId::value) }.toSet()
    val torn = { name: String ->
        val ids = REGION_ID.findAll(name).map { it.value }.filter { it != SketchPointId.ORIGIN.value }.toSet()
        ids.any { it in going && it !in staying } && ids.any { it in staying && it !in going }
    }
    return features.fold(this) { part, feature ->
        val link = part.linksOf(feature.id).filterIsInstance<Link.Sketch>().firstOrNull {
            it.sketch == sketch &&
                it.regions?.any(torn) == true
        }
        link?.let { part.unlinking(feature.id, it, evaluation) } ?: part
    }
}

// A point's or a curve's id in a region's name.
private val REGION_ID = Regex("[A-Z][0-9]+|O")
