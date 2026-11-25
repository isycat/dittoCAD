package dittocad.model.evaluation

import dittocad.kernel.construct.BaseSection
import dittocad.kernel.construct.Decomposition
import dittocad.kernel.construct.Decompositions
import dittocad.kernel.construct.FeaturePiece
import dittocad.kernel.construct.PieceReach
import dittocad.kernel.construct.PieceSection
import dittocad.kernel.construct.PrismSection
import dittocad.kernel.construct.PrismSections
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.TurnedPiece
import dittocad.kernel.construct.TurnedSection
import dittocad.kernel.construct.TurnedSections
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.model.document.AT_ORIGIN
import dittocad.model.document.BodyId
import dittocad.model.document.Direction
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FULL_TURN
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
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.document.UNSCALED
import dittocad.model.document.UNTURNED
import kotlin.math.abs
import kotlin.math.ceil

/**
 * This part with [feature], a solid read from a file, made again as the features that make it (Model: closed kinds, kinds
 * the part already has): a prism as a sketch of its section and an extrusion of it, else a solid every face of which
 * turns about one axis as a sketch of its half section and a whole-turn revolve, else prisms stacked as an extrusion
 * each, or a turned or stacked base with each hole, pocket, slot or flat in it an extrusion or a revolve cutting it, each
 * lug or pin standing out of it one adding to it. The first new
 * feature keeps the feature's id, name and where it stands, so its volume is the same volume, and every face another
 * feature reads is renamed to the new face that lies where it lay. Refused, saying why, where none of those make it, or
 * where made again it would differ. [evaluator] makes both, keeping the file it reads for the next ask.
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
    return remadeAsFound(original, solid, evaluator)
}

/**
 * [original], whose volume is [solid], made again as one feature where one makes it, else as several: each reading of it
 * as a base and pieces in turn, the likeliest first, until one makes it again. Else refused, saying why the likeliest
 * did not.
 */
private fun Part.remadeAsFound(original: Feature, solid: Body, evaluator: Evaluator): FeatureConversion {
    val prism = PrismSections.of(solid, Tolerance.DEFAULT)
    val turned = if (prism is Outcome.Done) null else TurnedSections.of(solid, Tolerance.DEFAULT)
    val several = if (prism is Outcome.Done || turned is Outcome.Done) null else Decompositions.of(solid, Tolerance.DEFAULT)
    val sizes = { rounded: Boolean -> Sizes(if (rounded) maxOf(TOUCHING, solid.fit) * ROUNDING_SHARE else null) }
    val readings: Sequence<(Boolean) -> List<MadeAgain>> = when {
        prism is Outcome.Done -> sequenceOf { rounded ->
            listOf(MadeAgain("profile", sketchOf(prism.value, sizes(rounded)), extrusionOf(prism.value, Operation.NewBody, sizes(rounded))))
        }
        turned is Outcome.Done -> sequenceOf { rounded ->
            listOf(MadeAgain("profile", sketchOf(turned.value, sizes(rounded)), revolveOf(turned.value)))
        }
        several is Outcome.Done -> several.value.take(READINGS_TRIED).map { decomposition ->
            { rounded: Boolean ->
                madeOf(decomposition, BodyId.of(original.id), (solid.bounds.max - solid.bounds.min).length, rounded, sizes(rounded))
            }
        }
        else -> return FeatureConversion.Refused(whyNot(solid, (several as Outcome.Failed).failure.message))
    }
    // Sizes in the fewest places, and a boss running into the base a whole number of millimetres, where that makes the
    // solid; else every size exactly as found.
    val tried = readings.map { made ->
        remadeAs(original, solid, made(true), evaluator).takeIf { it is FeatureConversion.Done }
            ?: remadeAs(original, solid, made(false), evaluator)
    }.iterator()
    val likeliest = tried.next()
    return likeliest.takeIf { it is FeatureConversion.Done } ?: tried.asSequence().firstOrNull { it is FeatureConversion.Done } ?: likeliest
}

/** How many readings of a solid as a base and pieces are built, the likeliest first, before it is refused. */
private const val READINGS_TRIED = 6

/** How far, as a share of how near a face made again must lie, a size may move to be written in fewer places. */
private const val ROUNDING_SHARE = 0.1

/**
 * Why no feature makes [solid] again, in a sentence: the faces no sketch draws, where it has some, else why no base and
 * cuts make it ([several]).
 */
private fun whyNot(solid: Body, several: String): String {
    val plain = { face: Face -> face.surface.let { it is Plane || it is Cylinder || it is Cone || it is Sphere || it is Torus } }
    return when (val curved = solid.faces.count { !plain(it) }) {
        0 -> "no extrusion or revolve makes it, nor one with cuts: $several"
        1 -> "a face of it is curved freely, not flat, round, conical, a ball or a ring, and no sketch draws it"
        else -> "$curved faces of it are curved freely, not flat, round, conical, a ball or a ring, and no sketch draws them"
    }
}

/** One feature a solid is made again of: a sketch, named for what it draws, and what [definition] makes of it. */
private class MadeAgain(val name: String, val sketch: SketchDefinition, val definition: (FeatureId) -> FeatureDefinition)

/** The features [decomposition] says make the volume [body]: its base first, then each boss and cut, through-all cuts [size] long. */
private fun madeOf(decomposition: Decomposition, body: BodyId, size: Double, whole: Boolean, sizes: Sizes): List<MadeAgain> {
    val into = TargetScope(TargetMode.LISTED, listOf(body))
    val base = when (val found = decomposition.base) {
        is BaseSection.Turned -> listOf(MadeAgain("profile", sketchOf(found.section, sizes), revolveOf(found.section)))
        is BaseSection.Stacked -> found.slabs.mapIndexed { i, slab ->
            MadeAgain(
                if (i ==
                    0
                ) {
                    "profile"
                } else {
                    "step $i"
                },
                sketchOf(slab, sizes),
                extrusionOf(slab, if (i == 0) Operation.NewBody else Operation.Add(into), sizes),
            )
        }
    }
    // Bosses first, so a cut through one cuts it too.
    val (bosses, cuts) = decomposition.pieces.partition { it.adds }
    val pieces = bosses.mapIndexed { i, piece -> pieceOf(piece, Extruded("boss ${i + 1}", Operation.Add(into), size, whole, sizes)) } +
        cuts.mapIndexed { i, piece -> pieceOf(piece, Extruded("cut ${i + 1}", Operation.Cut(into), size, whole = false, sizes)) }
    return base + pieces
}

/** [piece] as the feature [how] says: a revolve where it is turned, else an extrusion. */
private fun pieceOf(piece: FeaturePiece, how: Extruded): MadeAgain = when (piece) {
    is TurnedPiece -> (if (how.whole) piece.section else piece.exact).let { section ->
        MadeAgain(how.name, sketchOf(section, how.sizes), revolveOf(section, how.operation))
    }
    is PieceSection -> extrudedOf(piece, how)
}

/**
 * How a piece is made: as the feature [name] doing [operation], through-all [size] long, its depth a [whole] number of
 * millimetres where asked, sizes written by [sizes].
 */
private class Extruded(val name: String, val operation: Operation, val size: Double, val whole: Boolean, val sizes: Sizes)

/**
 * [piece] as the extrusion [how] says, one running without end as long as the solid, its depth rounded up to a whole
 * number of millimetres where asked.
 */
private fun extrudedOf(piece: PieceSection, how: Extruded): MadeAgain {
    val (distance, extent) = when (val reach = piece.reach) {
        is PieceReach.Depth ->
            (if (how.whole) plainNumber(ceil(reach.depth - WHOLE_SLACK)) else how.sizes.of(reach.depth)) to Extent.Distance
        PieceReach.Onward -> plainNumber(ceil(how.size)) to Extent.ThroughAll(Direction.ALONG)
        PieceReach.Through -> plainNumber(ceil(how.size)) to Extent.ThroughAll(Direction.BOTH)
    }
    val plane = FixedPlane(piece.origin.list, piece.x.list, piece.normal.list)
    return MadeAgain(how.name, sketchOf(plane, piece.loops, how.sizes)) { sketch ->
        ExtrudeFeature(ProfileDefinition.Sketched(sketch), "$distance mm", operation = how.operation, extent = extent)
    }
}

/** A revolve of [section]'s sketch, as far round as it turns, doing [operation]. */
private fun revolveOf(section: TurnedSection, operation: Operation = Operation.NewBody): (FeatureId) -> FeatureDefinition = { sketch ->
    val angle = if (section.angle >= TWO_PI) FULL_TURN else "${plainNumber(section.angle * DEGREES_PER_TURN / TWO_PI)} deg"
    RevolveFeature(ProfileDefinition.Sketched(sketch), RevolveAxis.OfSketch(SketchDirection.X), angle, operation)
}

private const val DEGREES_PER_TURN = 360.0

private fun extrusionOf(section: PrismSection, operation: Operation, sizes: Sizes): (FeatureId) -> FeatureDefinition = { sketch ->
    ExtrudeFeature(ProfileDefinition.Sketched(sketch), sizes.length(section.height), operation = operation)
}

/**
 * This part with [original], whose volume is [solid], made again as [made]: the first in its place, keeping its id, the
 * others after it in its element, each with the same place in the order and standing where it stands, where that makes
 * [solid] again.
 */
private fun Part.remadeAs(original: Feature, solid: Body, made: List<MadeAgain>, evaluator: Evaluator): FeatureConversion {
    val feature = original.id
    val (part, added) = made.foldIndexed(this to emptyList<FeatureId>()) { i, (part, added), one ->
        val (sketched, sketch) = part.adding("${original.name} ${one.name}", SketchFeature(one.sketch), original.priority, original.element)
        if (i == 0) {
            sketched.updating(feature) { it.copy(definition = one.definition(sketch)) } to added
        } else {
            val (next, id) = sketched.adding("${original.name} ${one.name}", one.definition(sketch), original.priority, original.element)
            next.updating(id) { it.standingAs(original) } to added + id
        }
    }
    val body = evaluator.ownBodyOf(part.feature(feature), part, added.map(part::feature))
        ?: return FeatureConversion.Refused("made again, it makes no volume")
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
            part.renamingFaces(feature, names.entries.associate { (read, new) -> read.value to checkNotNull(new).value })
        }
    }
}

/** This feature standing where [other] stands: at its location and rotation, grown and reflected as it is. */
internal fun Feature.standingAs(other: Feature) =
    copy(location = other.location, rotation = other.rotation, origin = other.origin, scale = other.scale, mirroredIn = other.mirroredIn)

/** How far over a whole number of millimetres a boss's depth may be and still be read as that number. */
private const val WHOLE_SLACK = 1e-9

/** How much of its volume a solid made again may differ by: what integrating it to the model's resolution leaves. */
internal const val VOLUME_SHARE = 1e-9

/**
 * The one volume [feature], with [with] acting on it, makes standing where its own numbers put it, in [part]'s scope, or
 * null.
 */
internal fun Evaluator.ownBodyOf(feature: Feature, part: Part, with: List<Feature> = emptyList()): Body? {
    val alone = (listOf(feature) + with).map {
        it.copy(location = AT_ORIGIN, rotation = UNTURNED, origin = AT_ORIGIN, scale = UNSCALED, mirroredIn = null)
    }
    val read = alone.flatMap { it.definition.sketchesRead }.toSet()
    val sketches = part.features.filter { it.definition is SketchFeature && it.id in read }
    val evaluation = evaluate(part.copy(features = sketches + alone))
    return evaluation.bodies.values.singleOrNull()
}

/** How near a face made again lies to the face read from a file: within what a file's solid is drawn to. */
internal const val TOUCHING = 1e-6

/** A sketch on the half plane [section] lies in, its x the axis, holding its loop, its sizes written by [sizes]. */
private fun sketchOf(section: TurnedSection, sizes: Sizes): SketchDefinition =
    sketchOf(FixedPlane(section.origin.list, section.axis.list, (section.axis cross section.across).list), listOf(section.loop), sizes)

/** A sketch on the bottom of the prism [section] is, its normal the way the prism runs, holding its loops. */
private fun sketchOf(section: PrismSection, sizes: Sizes): SketchDefinition =
    sketchOf(FixedPlane(section.origin.list, section.x.list, section.normal.list), section.loops, sizes)

/**
 * A sketch on [plane] holding [loops]: their corners as points, their pieces as lines and arcs, a whole circle as one,
 * held where they lie by the relations they hold and by sizes [sizes] writes.
 */
private fun sketchOf(plane: FixedPlane, loops: List<ProfileLoop.Path>, sizes: Sizes): SketchDefinition {
    val scale = loops.maxOf { loop -> (listOf(loop.start) + loop.segments.map(Segment::end)).maxOf { maxOf(abs(it.x), abs(it.y)) } }
    return loops.fold(SketchDefinition(fixed = plane)) { sketch, loop ->
        wholeCircle(loop)?.let { sketch.withCircle(it) } ?: sketch.withLoop(loop)
    }.sized(sizes, scale)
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
internal fun Part.renamingFaces(feature: FeatureId, names: Map<String, String>): Part {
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
