package dittocad.model.evaluation

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.DraftFeature
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.FixedPlane
import dittocad.model.document.Link
import dittocad.model.document.LoftFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Part
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature

/**
 * The part with [feature]'s [link] cut, freezing what it read in [evaluation] where it read it: a sketch's regions (and a
 * revolve's axis) as a frozen outline, a face's outline likewise, a plane or face it runs up to or reflects in as a
 * fixed plane, the face or plane a sketch is drawn on as its fixed plane. Each frozen copy names [link], to link again.
 * Null where [feature] has no such link, or what it links to was not there.
 */
fun Part.unlinking(feature: FeatureId, link: Link, evaluation: Evaluation): Part? =
    frozenDefinition(feature, link, evaluation)?.takeIf { link in linksOf(feature) }?.let { frozen ->
        updating(feature) { it.copy(definition = frozen) }
    }

private fun Part.frozenDefinition(feature: FeatureId, link: Link, evaluation: Evaluation): FeatureDefinition? {
    // Frozen in the coordinates of the element it stands in, so it goes where that element goes.
    val back = evaluation.placeOf(this, feature).inverse()
    val fixed by lazy { planeRead(link, evaluation)?.let { fixedPlane(it.transformed(back), link) } }
    return when (val definition = feature(feature).definition) {
        is ExtrudeFeature -> if (link == linkOf(definition.profile, null)) {
            frozenOutline(feature, link, evaluation)?.let { definition.copy(profile = it) }
        } else {
            fixed?.let { definition.copy(extent = Extent.UpToFixed(it)) }
        }
        is RevolveFeature -> frozenOutline(feature, link, evaluation)?.let { outline ->
            (link as? Link.Sketch)?.let {
                fixedAxis(definition.axis, it.sketch, evaluation)
            }?.let { definition.copy(profile = outline, axis = it) }
        }
        // Each profile freezes as the loft ran through it, whatever the loft or a later element did to its face since.
        is LoftFeature -> (evaluation.outcomes[feature] as? FeatureOutcome.Done)?.profiles
            ?.takeIf { it.size == definition.profiles.size }?.let { outlines ->
                definition.copy(
                    profiles = definition.profiles.mapIndexed { index, profile ->
                        if (linkOf(profile, null) == link) outlines[index].copy(from = link) else profile
                    },
                )
            }
        is MirrorFeature, is PlaneCutFeature, is DraftFeature -> fixed?.let { definition.reading(PlaneReference.Fixed(it)) }
        is SketchFeature -> fixed?.let {
            definition.copy(sketch = definition.sketch.copy(face = null, faceLink = null, on = null, fixed = it))
        }
        is ConstructionFeature -> frozenDatum(definition, evaluation.datums[feature]?.movedBy(back)) { fixed }
        else -> null
    }
}

// A construction plane on a face fixed where the face lay, as [fixed] gives it; a line on a round face's axis fixed where
// the axis lay.
private fun frozenDatum(definition: ConstructionFeature, placed: DatumGeometry?, fixed: () -> FixedPlane?) =
    when (val datum = definition.datum) {
        is Datum.OnFace -> fixed()?.let { definition.copy(datum = Datum.Fixed(it, datum.origin)) }
        is Datum.OnAxis -> (placed as? DatumGeometry.Line)?.let { line ->
            // A ray keeps its start and the way it runs, so its origin and direction are the axis's again.
            val direction = if (datum.runs == Direction.AGAINST) -line.direction else line.direction
            val point = listOf(line.origin.x, line.origin.y, line.origin.z)
            definition.copy(datum = Datum.FixedLine(point, listOf(direction.x, direction.y, direction.z), datum.runs, datum.link))
        }
        // A point between places on the model stays where it last lay.
        is Datum.Between, is Datum.Centroid -> (placed as? DatumGeometry.Point)?.let { point ->
            definition.copy(datum = Datum.Point(listOf(point.at.x, point.at.y, point.at.z).map(::lengthWritten)))
        }
        // A line or plane through places on the model stays where it last lay.
        is Datum.Through -> placed?.let(::fixedThrough)?.let { definition.copy(datum = it) }
        else -> null
    }

/** What [feature] read through [link] that unlinking froze, and is frozen still: the links it can take again. */
fun Part.frozenOf(feature: FeatureId): List<Link> = when (val definition = feature(feature).definition) {
    is ExtrudeFeature -> listOfNotNull(
        (definition.profile as? ProfileDefinition.Frozen)?.from,
        (definition.extent as? Extent.UpToFixed)?.plane?.from,
    )
    is RevolveFeature -> listOfNotNull((definition.profile as? ProfileDefinition.Frozen)?.from)
    is LoftFeature -> definition.profiles.mapNotNull { (it as? ProfileDefinition.Frozen)?.from }
    is MirrorFeature, is PlaneCutFeature, is DraftFeature -> listOfNotNull((definition.planeHeld as? PlaneReference.Fixed)?.plane?.from)
    is SketchFeature -> listOfNotNull(definition.sketch.fixed?.from)
    is ConstructionFeature -> listOfNotNull(
        (definition.datum as? Datum.Fixed)?.plane?.from,
        (definition.datum as? Datum.FixedLine)?.from?.let(Link::Face),
    )
    else -> emptyList()
}

/**
 * The part with [feature] linked again through [link], which a frozen copy of it names, the copy dropped: it follows
 * what it links to from the next evaluation, and waits, saying so, while that is not there. Null where nothing of it
 * was frozen from [link].
 */
fun Part.relinking(feature: FeatureId, link: Link): Part? =
    linkedDefinition(feature(feature).definition, link)?.takeIf { link in frozenOf(feature) }?.let { linked ->
        updating(feature) { it.copy(definition = linked) }
    }

private fun linkedDefinition(definition: FeatureDefinition, link: Link): FeatureDefinition? = when (definition) {
    is ExtrudeFeature -> linkedExtrusion(definition, link)
    is RevolveFeature -> profileOf(link)?.let {
        definition.copy(profile = it, axis = (link as? Link.Sketch)?.axis ?: definition.axis)
    }
    is LoftFeature -> profileOf(link)?.let { linked ->
        definition.copy(profiles = definition.profiles.map { if ((it as? ProfileDefinition.Frozen)?.from == link) linked else it })
    }
    is MirrorFeature, is PlaneCutFeature, is DraftFeature -> planeOf(link)?.let(definition::reading)
    is SketchFeature -> when (link) {
        is Link.Plane -> definition.sketch.copy(fixed = null, on = link.plane)
        is Link.Face -> definition.sketch.copy(fixed = null, faceLink = link.face)
        is Link.Sketch -> null
    }?.let { definition.copy(sketch = it) }
    is ConstructionFeature -> (link as? Link.Face)?.let { face ->
        when (val datum = definition.datum) {
            is Datum.Fixed -> definition.copy(datum = Datum.OnFace(face.face, datum.origin))
            is Datum.FixedLine -> definition.copy(datum = Datum.OnAxis(face.face, datum.runs))
            else -> null
        }
    }
    else -> null
}

/** [definition] with the profile it swept, or else the end it ran up to, read through [link] again. */
private fun linkedExtrusion(definition: ExtrudeFeature, link: Link): ExtrudeFeature? =
    if ((definition.profile as? ProfileDefinition.Frozen)?.from == link) {
        profileOf(link)?.let { definition.copy(profile = it) }
    } else {
        when (link) {
            is Link.Plane -> Extent.UpTo(link.plane)
            is Link.Face -> Extent.UpToFace(link.face)
            is Link.Sketch -> null
        }?.let { definition.copy(extent = it) }
    }

private fun profileOf(link: Link): ProfileDefinition? = when (link) {
    is Link.Sketch -> ProfileDefinition.Sketched(link.sketch, link.regions)
    is Link.Face -> ProfileDefinition.Face(link.face)
    is Link.Plane -> null
}

/** The outline [feature] swept through [link] in [evaluation], frozen and naming it; null where it swept none there. */
private fun frozenOutline(feature: FeatureId, link: Link, evaluation: Evaluation): ProfileDefinition.Frozen? = when (link) {
    is Link.Face -> (evaluation.outcomes[feature] as? FeatureOutcome.Done)?.swept
    is Link.Sketch -> evaluation.sketches[link.sketch]?.let { solved ->
        val regions = (solved.regions as? Outcome.Done)?.value.orEmpty().swept(link.regions)
        regions.takeIf { it.isNotEmpty() }?.let { found -> frozen(found.map { solved.frame to it.profile }) }
    }
    is Link.Plane -> null
}?.copy(from = link)

/** A revolve's [axis] in sketch [sketch]'s plane, fixed: its own axes stay as they are, a line of it is fixed where it was solved. */
private fun Part.fixedAxis(axis: RevolveAxis, sketch: FeatureId, evaluation: Evaluation): RevolveAxis? = when (axis) {
    is RevolveAxis.OfSketch, is RevolveAxis.Fixed, is RevolveAxis.About -> axis
    is RevolveAxis.Line -> {
        val drawn = (featureOrNull(sketch)?.definition as? SketchFeature)?.sketch
        val line = drawn?.curvesById?.get(axis.line) as? SketchCurve.Line
        val points = evaluation.sketches[sketch]?.geometry?.points
        val start = line?.let { points?.get(it.start) }
        val end = line?.let { points?.get(it.end) }
        if (start == null || end == null) null else RevolveAxis.Fixed(listOf(start.x, start.y), listOf(end.x - start.x, end.y - start.y))
    }
}

/** The plane [link] names, for a mirror or a cut by a plane to read again; null for a sketch. */
private fun planeOf(link: Link): PlaneReference? = when (link) {
    is Link.Plane -> PlaneReference.Construction(link.plane)
    is Link.Face -> PlaneReference.Face(link.face)
    is Link.Sketch -> null
}
