package dittocad.model.evaluation

import dittocad.kernel.construct.PrismSection
import dittocad.kernel.construct.PrismSections
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.TurnedSection
import dittocad.kernel.construct.TurnedSections
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.model.document.AT_ORIGIN
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureConversion
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.FixedPlane
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchDirection
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.document.UNSCALED
import dittocad.model.document.UNTURNED
import kotlin.math.abs

/**
 * This part with [feature], a solid read from a file, made again as the features that make it (Model: closed kinds, kinds
 * the part already has): a prism as a sketch of its section and an extrusion of it, else a solid every face of which
 * turns about one axis as a sketch of its half section and a whole-turn revolve. The new feature keeps the feature's id,
 * name and where it stands, so its volume is the same volume, and every face another feature reads is renamed to the
 * new face that lies where it lay. Refused, saying why, where the solid is neither, or where made again it would differ.
 * [evaluator] makes both, keeping the file it reads for the next ask.
 */
fun Part.remadeAsFeatures(feature: FeatureId, evaluator: Evaluator = Evaluator()): FeatureConversion {
    val original = featureOrNull(feature)
    val read = original?.definition as? ImportedFeature
    val solid = original?.takeIf { read?.fromFile == true }?.let { evaluator.ownBodyOf(it, this) }
    val refusal = when {
        original == null -> "no feature ${feature.value}"
        read == null || !read.fromFile -> "only a solid read from a file is made again as features"
        original.faceLocations.isNotEmpty() || original.faceRotations.isNotEmpty() ->
            "faces of it are moved or rotated; it is made again only as the file gives it"
        solid == null -> "the file holds more than one solid, or none"
        else -> null
    }
    if (refusal != null || original == null || solid == null) return FeatureConversion.Refused(refusal.orEmpty())
    val prism = PrismSections.of(solid, Tolerance.DEFAULT)
    val turned = if (prism is Outcome.Done) null else TurnedSections.of(solid, Tolerance.DEFAULT)
    return when {
        prism is Outcome.Done -> remadeAs(original, solid, sketchOf(prism.value), extrusionOf(prism.value), evaluator)
        turned is Outcome.Done -> remadeAs(original, solid, sketchOf(turned.value), ::revolveOf, evaluator)
        else -> FeatureConversion.Refused(
            "it is neither a prism (${(prism as Outcome.Failed).failure.message}) nor turned " +
                "(${(turned as Outcome.Failed).failure.message})",
        )
    }
}

private fun revolveOf(sketch: FeatureId) =
    RevolveFeature(ProfileDefinition.Sketched(sketch), RevolveAxis.OfSketch(SketchDirection.X), operation = Operation.NewBody)

private fun extrusionOf(section: PrismSection): (FeatureId) -> FeatureDefinition = { sketch ->
    ExtrudeFeature(ProfileDefinition.Sketched(sketch), "${plainNumber(section.height)} mm")
}

/**
 * This part with [original], whose volume is [solid], made again as what [made] makes of the new sketch [sketch], where
 * that makes [solid] again.
 */
private fun Part.remadeAs(
    original: Feature,
    solid: Body,
    sketch: SketchDefinition,
    made: (FeatureId) -> FeatureDefinition,
    evaluator: Evaluator,
): FeatureConversion {
    val feature = original.id
    val (sketched, sketchId) = adding("${original.name} profile", SketchFeature(sketch), original.priority, original.element)
    val remade = sketched.updating(feature) { it.copy(definition = made(sketchId)) }
    val body = evaluator.ownBodyOf(remade.feature(feature), remade) ?: return FeatureConversion.Refused("made again, it makes no volume")
    val near = maxOf(TOUCHING, solid.fit)
    val names = TurnedSections.matched(solid, body, near)
    val missing = names.entries.firstOrNull { it.value == null }?.key
    val extra = TurnedSections.matched(body, solid, near).entries.firstOrNull { it.value == null }?.key
    val volume = solid.properties.volume
    return when {
        missing != null -> FeatureConversion.Refused("made again, no face lies where ${missing.value} lay")
        extra != null -> FeatureConversion.Refused("made again, it has a face, ${extra.value}, the file does not")
        abs(body.properties.volume - volume) > VOLUME_SHARE * volume + near * solid.properties.area ->
            FeatureConversion.Refused("made again, its volume differs from the file's")
        else -> FeatureConversion.Done {
            remade.renamingFaces(feature, names.entries.associate { (read, new) -> read.value to checkNotNull(new).value })
        }
    }
}

/** How much of its volume a solid made again may differ by: what integrating it to the model's resolution leaves. */
private const val VOLUME_SHARE = 1e-9

/** The one volume [feature] makes standing where its own numbers put it, in [part]'s scope, or null. */
private fun Evaluator.ownBodyOf(feature: Feature, part: Part): Body? {
    val alone = feature.copy(location = AT_ORIGIN, rotation = UNTURNED, origin = AT_ORIGIN, scale = UNSCALED, mirroredIn = null)
    val sketches = part.features.filter { it.definition is SketchFeature && it.id in alone.definition.sketchesRead }
    val evaluation = evaluate(part.copy(features = sketches + alone))
    return evaluation.bodies.values.singleOrNull()
}

/** How near a face made again lies to the face read from a file: within what a file's solid is drawn to. */
private const val TOUCHING = 1e-6

/** A sketch on the half plane [section] lies in, its x the axis, holding its loop. */
private fun sketchOf(section: TurnedSection): SketchDefinition =
    sketchOf(FixedPlane(section.origin.list, section.axis.list, (section.axis cross section.across).list), listOf(section.loop))

/** A sketch on the bottom of the prism [section] is, its normal the way the prism runs, holding its loops. */
private fun sketchOf(section: PrismSection): SketchDefinition =
    sketchOf(FixedPlane(section.origin.list, section.x.list, section.normal.list), section.loops)

/** A sketch on [plane] holding [loops]: their corners as points, their pieces as lines and arcs, a whole circle as one. */
private fun sketchOf(plane: FixedPlane, loops: List<ProfileLoop.Path>): SketchDefinition =
    loops.fold(SketchDefinition(fixed = plane)) { sketch, loop ->
        wholeCircle(loop)?.let { sketch.withCircle(it) } ?: sketch.withLoop(loop)
    }

/** The circle [loop] is, where it is one, as a whole circle's section is: two halves about one centre. */
private fun wholeCircle(loop: ProfileLoop.Path): Pair<Vec2, Double>? {
    val halves = loop.segments.filterIsInstance<Segment.ArcTo>().takeIf { it.size == 2 && loop.segments.size == 2 } ?: return null
    return halves.first().centre.takeIf { it == halves.last().centre }?.let { it to it.distanceTo(loop.start) }
}

private fun SketchDefinition.withCircle(circle: Pair<Vec2, Double>): SketchDefinition {
    val (withCentre, centre) = addingPoint(circle.first.x, circle.first.y)
    return withCentre.addingCurve { SketchCurve.Circle(it, centre, circle.second) }.first
}

/** This sketch with [loop]'s corners as points and its pieces as lines and arcs through them, held as they lie. */
private fun SketchDefinition.withLoop(loop: ProfileLoop.Path): SketchDefinition {
    val corners = listOf(loop.start) + loop.segments.map(Segment::end).dropLast(1)
    val (withPoints, ids) = corners.fold(this to emptyList<SketchPointId>()) { (sketch, ids), p ->
        sketch.addingPoint(p.x, p.y).let { (next, id) -> next to ids + id }
    }
    val (drawn, curves) = loop.segments.foldIndexed(withPoints to emptyList<SketchCurveId>()) { i, (sketch, curves), segment ->
        val (from, to) = ids[i] to ids[(i + 1) % ids.size]
        when (segment) {
            is Segment.LineTo -> sketch.addingCurve { SketchCurve.Line(it, from, to) }
            is Segment.ArcTo -> sketch.addingPoint(segment.centre.x, segment.centre.y).let { (withCentre, centre) ->
                val radius = segment.centre.distanceTo(corners[i])
                val (start, end) = if (segment.counterclockwise) from to to else to to from
                withCentre.addingCurve { SketchCurve.Arc(it, centre, start, end, radius) }
            }
            is Segment.CurveTo -> error("a section found of a file's solid holds no B-spline")
        }.let { (next, curve) -> next to curves + curve }
    }
    val size = corners.maxOf { maxOf(abs(it.x), abs(it.y)) }
    return held(loop, corners, size).fold(drawn) { sketch, relation -> sketch.constrained(relation(curves, ids)) }
}

/**
 * The relations the pieces of [loop], from [corners], hold exactly, to the share of [size] doubles carry: lines along
 * the sketch's x or its y, and pieces meeting smoothly. Each is given the sketch's curves and points.
 */
private fun held(
    loop: ProfileLoop.Path,
    corners: List<Vec2>,
    size: Double,
): List<(List<SketchCurveId>, List<SketchPointId>) -> SketchConstraint> {
    val near = EXACT_SHARE * size
    val segments = loop.segments
    val lines = segments.indices.mapNotNull { i ->
        val way = segments[i].end - corners[i]
        when {
            segments[i] !is Segment.LineTo -> null
            abs(way.y) <= near -> { curves: List<SketchCurveId>, _: List<SketchPointId> -> SketchConstraint.Horizontal(curves[i]) }
            abs(way.x) <= near -> { curves: List<SketchCurveId>, _: List<SketchPointId> -> SketchConstraint.Vertical(curves[i]) }
            else -> null
        }
    }
    val smooth = segments.indices.mapNotNull { i ->
        val next = (i + 1) % segments.size
        val at = corners[next]
        val (a, b) = segments[i] to segments[next]
        val ways = listOf(a, b).zip(listOf(corners[i], at)).map { (segment, from) -> directionAt(segment, from, at) }
        val turn = abs(ways[0].x * ways[1].y - ways[0].y * ways[1].x)
        when {
            turn > EXACT_SHARE || (a is Segment.LineTo && b is Segment.LineTo) -> null
            a is Segment.LineTo -> { curves: List<SketchCurveId>, points: List<SketchPointId> ->
                SketchConstraint.Tangent(curves[i], curves[next], points[next])
            }
            b is Segment.LineTo -> { curves: List<SketchCurveId>, points: List<SketchPointId> ->
                SketchConstraint.Tangent(curves[next], curves[i], points[next])
            }
            else -> { curves: List<SketchCurveId>, _: List<SketchPointId> -> SketchConstraint.RoundsTouching(curves[i], curves[next]) }
        }
    }
    return lines + smooth
}

/** The unit direction [segment], from [from], runs in at [at], one of its ends. */
private fun directionAt(segment: Segment, from: Vec2, at: Vec2): Vec2 = when (segment) {
    is Segment.ArcTo -> (at - segment.centre).let { out -> if (segment.counterclockwise) Vec2(-out.y, out.x) else Vec2(out.y, -out.x) }
    else -> segment.end - from
}.let { it * (1.0 / it.length) }

/** How near, as a share of the section's size, a relation must already hold for the sketch to hold it. */
private const val EXACT_SHARE = 1e-12

private val dittocad.kernel.math.Vec3.list: List<Double> get() = listOf(x, y, z)

/**
 * This part with every name of a face [feature] made that [names] holds written as it says, in every other feature
 * and in the feature's own face materials.
 */
private fun Part.renamingFaces(feature: FeatureId, names: Map<String, String>): Part {
    val pattern = Regex(names.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) + "(?![A-Za-z0-9_])" })
    val rename = { text: String -> pattern.replace(text) { names.getValue(it.value) } }
    return copy(
        features = features.map { other ->
            when (other.id) {
                feature -> other.copy(faceMaterials = other.faceMaterials.mapKeys { (name, _) -> rename(name) })
                else -> other.copy(definition = DocumentFormat.rewritingNames(other.definition, rename))
            }
        },
    )
}
