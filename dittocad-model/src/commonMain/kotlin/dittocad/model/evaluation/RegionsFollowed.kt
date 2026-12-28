package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Link
import dittocad.model.document.LoftFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SweepFeature
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * This part, an edit of [before], with every profile that names regions of a sketch naming them as the edit left them. A
 * region is named by its corners, so a corner added, rounded or taken away, or a line drawn across it, names it anew:
 * what lies where the region lay is what it became. A region that is gone keeps its name, and what runs through it
 * says so. Sizes and places are solved with [parameters].
 */
fun Part.followingRegions(before: Part, parameters: Map<String, Quantity>): Part {
    if (features === before.features || sketchDefinitions === before.sketchDefinitions) return this
    val named = features.flatMapTo(LinkedHashSet()) { feature -> feature.definition.regionsNamed().map { it.first } }
    val renamed = named.mapNotNull { id ->
        val was = before.featureOrNull(id)?.let(::sketchIn)
        val next = featureOrNull(id)?.let(::sketchIn)
        if (was == null || next == null || was.outlineIds() == next.outlineIds()) return@mapNotNull null
        val (old, new) = (regionsAlone(was, parameters) ?: return@mapNotNull null) to
            (regionsAlone(next, parameters) ?: return@mapNotNull null)
        id to { region: String -> if (new.any { it.name == region }) listOf(region) else successors(old.swept(listOf(region)), new) }
    }.toMap()
    if (renamed.isEmpty()) return this
    return features.fold(this) { part, feature ->
        val next = feature.definition.namingRegions { sketch, regions ->
            renamed[sketch]?.let { of -> regions.flatMap { region -> of(region).ifEmpty { listOf(region) } }.distinct() } ?: regions
        }
        if (next == feature.definition) part else part.updating(feature.id) { it.copy(definition = next) }
    }
}

/** The regions [sketch] bounds solved on its own, in its own plane; null where it cannot be solved or bounds none cleanly. */
private fun regionsAlone(sketch: SketchDefinition, parameters: Map<String, Quantity>): List<SketchRegion>? = try {
    solveSketch(sketch, parameters).on(Frame.WORLD).regions.orNull()
} catch (_: SketchSetupFailure) {
    null
}

/** What names this sketch's regions and closes them: its curves by the points they run between, and what joins or holds those. */
private fun SketchDefinition.outlineIds(): Pair<List<Any>, List<SketchConstraint>> =
    curves.map { Triple(it.id, it.points, it.construction) } to
        constraints.filter { it is SketchConstraint.Coincident || it is SketchConstraint.OnCurve }

/**
 * The names of the regions of [now] that lie where [was] lay, or that it grew into with a corner of its own kept. One round
 * it with no corner in common, as the square a square was taken out of, is another region, though its middle lay in it.
 */
private fun successors(was: List<SketchRegion>, now: List<SketchRegion>): List<String> = was.flatMap { old ->
    val at = pointIn(old.profile)
    val lying = now.filter { region ->
        val kept = region.corners.any { it in old.corners }
        ((kept || areaOf(region.profile) <= areaOf(old.profile)) && pointIn(region.profile)?.let { old.profile.holds(it) } == true) ||
            (kept && at != null && region.profile.holds(at))
    }
    lying.map { it.name }
}.distinct()

/**
 * What became of the region named [gone] of [sketch], solved as [geometry] in [frame], whose name none of [regions] has:
 * those inside the outline it names, cut now by curves dragged across it; else the one region most of its corners are
 * still corners of, as after a line was taken out and another drawn. Empty where neither is there.
 */
internal fun followed(
    gone: String,
    sketch: SketchDefinition,
    geometry: SketchGeometry,
    frame: Frame,
    regions: List<SketchRegion>,
): List<String> {
    // Two parts of a circle were once one name, where a line cuts it: that name is both of them.
    val parts = if (ARCS in gone) regions.filter { it.name.startsWith(gone + ARCS) } else emptyList()
    if (parts.isNotEmpty()) return parts.map { it.name }
    val corners = SketchRegion.cornersNamed(gone)
    val outline = sketch.outlineOf(corners, geometry)
        ?.let { alone -> regionsOf(alone, geometry, frame, null).orNull() }.orEmpty().filter { it.corners.size == corners.size }
    return successors(outline, regions).ifEmpty {
        // The region across a curve shares both of that curve's ends: what became of this one shares more than those.
        regions.filter { region ->
            val kept = region.corners.count { it in corners }
            2 * kept > corners.size && sketch.curves.all { kept > it.ends.size }
        }.singleOrNull()?.let { listOf(it.name) }.orEmpty()
    }
}

/** This sketch with only the curves between [corners], or the circle they name: what bounded the region so named. */
private fun SketchDefinition.outlineOf(corners: Set<String>, geometry: SketchGeometry): SketchDefinition? {
    val joined = constraints.filterIsInstance<SketchConstraint.Coincident>()
    // A corner may be named by a point that only lies there, as the origin under it.
    val places = geometry.points.filterKeys { it.value in corners }.values.toSet()
    val meeting = geometry.points.filterValues { it in places }.keys.mapTo(corners.toMutableSet()) { it.value }
    // Every point joined to a corner is that corner.
    do {
        val more = joined.filter { (it.a.value in meeting) != (it.b.value in meeting) }.flatMap { listOf(it.a.value, it.b.value) }
    } while (meeting.addAll(more))
    val kept = curves.filter { curve ->
        if (curve is SketchCurve.Circle) curve.id.value in corners else curve.ends.isNotEmpty() && curve.ends.all { it.value in meeting }
    }
    val held = constraints.filter { it is SketchConstraint.Coincident || (it is SketchConstraint.OnCurve && it.point.value in meeting) }
    return copy(curves = kept, constraints = held, texts = emptyList()).takeIf { kept.isNotEmpty() }
}

/** The sketches whose regions this names, with the regions: a profile it sweeps or runs through, or a frozen one's link back. */
private fun FeatureDefinition.regionsNamed(): List<Pair<FeatureId, List<String>>> = buildList {
    namingRegions { sketch, regions -> regions.also { add(sketch to it) } }
}

/** This with every list of a sketch's regions it names as [named] gives it. */
private fun FeatureDefinition.namingRegions(named: (FeatureId, List<String>) -> List<String>): FeatureDefinition {
    val next = { profile: ProfileDefinition ->
        when (profile) {
            is ProfileDefinition.Sketched -> profile.regions?.let { profile.copy(regions = named(profile.sketch, it)) } ?: profile
            is ProfileDefinition.Frozen -> (profile.from as? Link.Sketch)?.let { link ->
                link.regions?.let { profile.copy(from = link.copy(regions = named(link.sketch, it))) }
            } ?: profile
            else -> profile
        }
    }
    return when (this) {
        is ExtrudeFeature -> copy(profile = next(profile))
        is RevolveFeature -> copy(profile = next(profile))
        is SweepFeature -> copy(profile = next(profile))
        is LoftFeature -> copy(profiles = profiles.map(next))
        else -> this
    }
}

/** Whether [at] lies inside this profile: inside its outside and outside its holes. */
fun Profile.holds(at: Vec2): Boolean = inside(loopPoints(outer), at) && holes.none { inside(loopPoints(it), at) }

/** The area [profile] fills, its holes left out, as its outlines are followed. */
private fun areaOf(profile: Profile): Double = areaIn(profile.outer) - profile.holes.sumOf(::areaIn)

private fun areaIn(loop: ProfileLoop): Double = loopPoints(loop).let { points ->
    abs(points.indices.sumOf { points[it] cross points[(it + 1) % points.size] }) / 2
}

/** A point well inside [profile]: the middle of the widest stretch of it level with the middle of two of its corners' heights. */
private fun pointIn(profile: Profile): Vec2? {
    val loops = (listOf(profile.outer) + profile.holes).map(::loopPoints)
    val heights = loops.flatten().map { it.y }.distinct().sorted()
    val (low, high) = heights.zipWithNext().maxByOrNull { (a, b) -> b - a } ?: return null
    val level = (low + high) / 2
    val crossings = loops.flatMap { points ->
        points.indices.mapNotNull { index ->
            val (a, b) = points[index] to points[(index + 1) % points.size]
            if ((a.y > level) != (b.y > level)) a.x + (level - a.y) / (b.y - a.y) * (b.x - a.x) else null
        }
    }.sorted()
    return crossings.chunked(2).filter { it.size == 2 }.maxByOrNull { (from, to) -> to - from }
        ?.let { (from, to) -> Vec2((from + to) / 2, level) }
}

/** A loop as the points it runs through, its arcs and circles in short steps, to fill and to test against. */
fun loopPoints(loop: ProfileLoop): List<Vec2> = when (loop) {
    is ProfileLoop.Round -> (0 until STEPS).map { loop.centre + Vec2(cos(2 * PI * it / STEPS), sin(2 * PI * it / STEPS)) * loop.radius }
    is ProfileLoop.Path -> (listOf(loop.start) + loop.segments.map { it.end }).zipWithNext().zip(loop.segments).flatMap { (ends, segment) ->
        val (from, to) = ends
        when (segment) {
            is Segment.LineTo -> listOf(from)
            is Segment.ArcTo -> arcSteps(from, to, segment)
            is Segment.CurveTo -> curveSteps(segment.curve)
        }
    }
}

/** How far [arc] turns from [from] to [to], about its centre: positive counterclockwise. */
fun turnOf(from: Vec2, to: Vec2, arc: Segment.ArcTo): Double {
    val start = atan2(from.y - arc.centre.y, from.x - arc.centre.x)
    val end = atan2(to.y - arc.centre.y, to.x - arc.centre.x)
    return (end - start).let { if (arc.counterclockwise) (it + 2 * PI) % (2 * PI) else -((start - end + 2 * PI) % (2 * PI)) }
}

private fun arcSteps(from: Vec2, to: Vec2, arc: Segment.ArcTo): List<Vec2> {
    val radius = from.distanceTo(arc.centre)
    val start = atan2(from.y - arc.centre.y, from.x - arc.centre.x)
    val turn = turnOf(from, to, arc)
    return (0 until STEPS).map { arc.centre + Vec2(cos(start + turn * it / STEPS), sin(start + turn * it / STEPS)) * radius }
}

/** Points along [curve] from its start, short of its end: [CURVE_STEPS] to each of its pieces. */
fun curveSteps(curve: BSplineCurve): List<Vec2> = curve.knots.distinct().zipWithNext().flatMap { (a, b) ->
    (0 until CURVE_STEPS).map { curve.point(a + (b - a) * it / CURVE_STEPS).let { p -> Vec2(p.x, p.y) } }
}

/** Whether [at] lies inside the polygon [points], by the crossings of a ray to its right. */
fun inside(points: List<Vec2>, at: Vec2): Boolean = points.indices.count { index ->
    val a = points[index]
    val b = points[(index + 1) % points.size]
    (a.y > at.y) != (b.y > at.y) && at.x < a.x + (at.y - a.y) / (b.y - a.y) * (b.x - a.x)
} % 2 == 1

// How finely an arc or a circle is followed, to fill a region and to find the one under the pointer.
private const val STEPS = 72

// Points to each piece of a curve a formula draws, to fill and measure it by: its pieces are already short.
private const val CURVE_STEPS = 4
