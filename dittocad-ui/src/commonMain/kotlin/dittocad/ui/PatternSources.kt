package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material.icons.outlined.ViewWeek
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.model.document.AssemblyId
import dittocad.model.document.PartId
import dittocad.model.document.PartPattern
import dittocad.model.document.PatternWay
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.partsWithin
import dittocad.model.evaluation.patternHolding
import dittocad.model.evaluation.patternHoldingAssembly
import dittocad.model.evaluation.patterningParts
import dittocad.model.evaluation.settingPatternWay
import dittocad.viewport.FaceKey
import kotlin.math.ceil

/** What a pattern repeats, parts and assemblies, and the face or edge picked to set its direction or plane, where one was. */
internal data class PatternSources(val parts: List<PartId>, val assemblies: List<AssemblyId>, val way: Pick? = null)

/**
 * The parts and assemblies picked whole, the document looked at whole, that a pattern would repeat; null where none
 * are, or one is already a pattern's copy. A face or an edge of another part clicked with Ctrl after a part, which picks
 * the part's face and it, repeats the first face's part along, round or in the second, its way chosen first.
 */
internal fun Session.partsToPattern(): PatternSources? {
    if (view.inPart) return null
    facesToPattern()?.let { return it }
    val picked = when (val selection = view.selection) {
        is Selection.Rows -> selection.rows
        null -> return null
        else -> listOf(selection)
    }
    val parts = picked.filterIsInstance<Selection.Part>().map { it.id }
    val assemblies = picked.filterIsInstance<Selection.Assembly>().map { it.id }
    val copy = parts.any { document.patternHolding(it) != null } || assemblies.any { document.patternHoldingAssembly(it) != null }
    return PatternSources(parts, assemblies).takeIf {
        parts.size + assemblies.size == picked.size && picked.isNotEmpty() && !copy &&
            assemblies.all { document.partsWithin(it).isNotEmpty() }
    }
}

/**
 * A face of a part and a face or an edge of another picked, as a part and either of those clicked with Ctrl: the face's
 * part, the other as its way.
 */
private fun Session.facesToPattern(): PatternSources? {
    // Two parts picked by their faces are taken as those two faces, as Join takes them (regression case 625).
    val picks = facesPickedToJoin()?.takeIf { view.selection !is Selection.Faces }?.let { (a, b) -> picked(listOf(a, b)).picks }
        ?: view.selection.picks
    val first = picks.faces.firstOrNull() ?: return null
    val way = when {
        picks.vertices.isNotEmpty() || picks.datums.isNotEmpty() -> null
        picks.faces.size == 2 && picks.edges.isEmpty() -> picks.faces[1].let { Pick.OnFace(it) to it.body }
        picks.faces.size == 1 && picks.edges.size == 1 -> picks.edges[0].let { Pick.OnEdge(it) to it.body }
        else -> null
    } ?: return null
    val part = view.drawing.partOf(first.body)
    val apart = part != view.drawing.partOf(way.second) && document.patternHolding(part) == null
    return PatternSources(listOf(part), emptyList(), way.first).takeIf { apart }
}

/**
 * Repeats the parts and assemblies picked whole in a row along X, three places in all, each half as far again as they
 * are wide apart, as linked instances that follow them; the next click sets which way they go, as a pattern of a
 * part's volumes takes it ([partRepeatPicked]).
 */
internal fun Session.patternParts() {
    val sources = partsToPattern() ?: return
    val spacing = boundsOf(sources)?.let { spacingAlong(it, Vec3.X) } ?: 1L
    val name = freeName(PATTERN, document.patterns.map { it.name })
    val way = PatternWay.Row(listOf(1.0, 0.0, 0.0), "$spacing mm", COUNT)
    changeDocument(document.patterningParts(sources.parts, name, way, sources.assemblies))
    takeWay(name, sources)
}

/**
 * Gives pattern [name] the way picked with [sources] before the command, or waits for the next click to give it one, as
 * where what was picked gives it none: an edge for a mirror.
 */
private fun Session.takeWay(name: String, sources: PatternSources) {
    val pattern = document.patterns.firstOrNull { it.name == name } ?: return
    sources.way?.let { wayPicked(pattern, it) }?.let { changeDocument(document.settingPatternWay(name, it)) } ?: run {
        view.pickingPattern = pattern
    }
}

/**
 * Reflects the parts and assemblies picked whole across a plane square to X just past them, a quarter of their width
 * clear, as linked mirror images that follow them; the next click on a flat face reflects them in that face's plane
 * instead, as a mirror of a part's volumes takes it.
 */
internal fun Session.mirrorParts() {
    val sources = partsToPattern() ?: return
    val bounds = boundsOf(sources)
    val at = bounds?.let { ceil(it.maxX + (it.maxX - it.minX) * MIRROR_CLEAR) } ?: 0.0
    val name = freeName(MIRROR, document.patterns.map { it.name })
    val way = PatternWay.Mirror(listOf(1.0, 0.0, 0.0), startingSize(at))
    changeDocument(document.patterningParts(sources.parts, name, way, sources.assemblies))
    takeWay(name, sources)
}

/**
 * Gives pattern [name], waiting for a click, what [pick] gives it, the model as drawn: a mirror the plane of a flat face
 * or of a part's construction plane; a pattern a round face's axis or a construction line to repeat round, a straight
 * edge to repeat along, or a flat face or a construction plane to repeat square to, the way it faces, its copies half
 * as far again apart as they are wide that way. Anything else changes nothing.
 */
internal fun Session.partRepeatPicked(name: String, pick: Pick?) {
    // One click, taken or not, ends the wait.
    view.pickingPattern = null
    val pattern = document.patterns.firstOrNull { it.name == name } ?: return
    val way = pick?.let { wayPicked(pattern, it) } ?: return
    changeDocument(document.settingPatternWay(name, way))
}

/** What [pick], the model as drawn, gives [pattern]: see [partRepeatPicked]; null where it gives none. */
private fun Session.wayPicked(pattern: PartPattern, pick: Pick): PatternWay? = when (pick) {
    is Pick.OnDatum -> assemblyDatums()[pick.feature]?.let { wayFromDatum(pattern, it) }
    is Pick.OnFace -> wayFromFace(pattern, pick.key)
    // Where it is drawn: a part placed among others draws its solid's own volume moved, read where it is drawn.
    is Pick.OnEdge -> (view.shown.asDrawn(pick.key).analytic as? Line)?.takeIf { pattern.way !is PatternWay.Mirror }
        ?.let { rowAlong(pattern, it.direction) }
    is Pick.OnVertex -> null
}

/** What [key]'s face, where it is drawn, gives [pattern]: see [partRepeatPicked]. */
private fun Session.wayFromFace(pattern: PartPattern, key: FaceKey): PatternWay? {
    val drawn = view.shown.asDrawn(key)
    val surface = drawn.analytic
    return when {
        surface is Plane -> {
            val normal = if (drawn.forward) surface.frame.z else -surface.frame.z
            if (pattern.way is PatternWay.Mirror) {
                PatternWay.Mirror(normal.numbers(), startingSize(normal dot surface.frame.origin))
            } else {
                rowAlong(pattern, normal)
            }
        }
        pattern.way is PatternWay.Mirror -> null
        surface is Cylinder -> roundAbout(pattern, surface.frame.origin, surface.frame.z)
        surface is Cone -> roundAbout(pattern, surface.frame.origin, surface.frame.z)
        else -> null
    }
}

/**
 * What a part's construction geometry, where the part stands, gives [pattern]: a mirror a plane to reflect in; a pattern
 * a line to repeat round or a plane to repeat square to.
 */
private fun Session.wayFromDatum(pattern: PartPattern, datum: DatumGeometry): PatternWay? = when {
    datum is DatumGeometry.Plane && pattern.way is PatternWay.Mirror ->
        PatternWay.Mirror(datum.frame.z.numbers(), startingSize(datum.frame.z dot datum.frame.origin))
    datum is DatumGeometry.Plane -> rowAlong(pattern, datum.frame.z)
    datum is DatumGeometry.Line && pattern.way !is PatternWay.Mirror -> roundAbout(pattern, datum.origin, datum.direction)
    else -> null
}

/** [pattern] in a row along [direction], as many as it holds, half as far again apart as its sources are wide that way. */
private fun Session.rowAlong(pattern: PartPattern, direction: Vec3): PatternWay {
    val spacing = boundsOf(PatternSources(pattern.sources, pattern.assemblies))?.let { spacingAlong(it, direction) } ?: 1L
    return PatternWay.Row(direction.normalized().numbers(), "$spacing mm", pattern.way.count)
}

/** [pattern] round the line through [origin] along [axis], as many as it holds, evenly the whole way round. */
private fun roundAbout(pattern: PartPattern, origin: Vec3, axis: Vec3): PatternWay {
    val count = pattern.way.count.coerceAtLeast(1)
    val angle = if (FULL_TURN % count == 0) "${FULL_TURN / count} deg" else Language.spoken.deg(FULL_TURN, count)
    return PatternWay.Round(origin.numbers(), axis.normalized().numbers(), angle, count)
}

private fun Vec3.numbers() = listOf(x, y, z)

private const val FULL_TURN = 360

/** The box round [sources] as they stand; null where they make nothing. */
private fun Session.boundsOf(sources: PatternSources): Aabb? =
    (sources.parts + sources.assemblies.flatMap { assembly -> document.partsWithin(assembly).map { it.id } }).flatMap { part ->
        val placed = Joining.placementOf(document, part)
        resultOf(part).evaluation.bodies.values.flatMap { body -> body.bounds.corners.map(placed::point) }
    }.takeIf { it.isNotEmpty() }?.let(Aabb::of)

/** The pattern [assembly] is a source or a copy in, where it is in one. */
internal fun Session.patternOfAssembly(assembly: AssemblyId): PartPattern? =
    document.patternHoldingAssembly(assembly) ?: document.patterns.firstOrNull { assembly in it.assemblies }

/** The pattern [part] is a source or a copy in, where it is in one. */
internal fun Session.patternOf(part: PartId): PartPattern? =
    document.patternHolding(part) ?: document.patterns.firstOrNull { part in it.sources }

/** The command repeating the parts and assemblies picked whole as a pattern of linked instances, listed under [category]. */
internal fun patternPartsCommand(category: String) = Command(
    PATTERN_PARTS,
    Language.spoken.patternParts(),
    category,
    Icons.Outlined.ViewWeek,
    forSelection = true,
    available = { workspace -> workspace.front?.partsToPattern() != null },
) { workspace -> workspace.front?.patternParts() }

/** The command reflecting the parts and assemblies picked whole as linked mirror images, listed under [category]. */
internal fun mirrorPartsCommand(category: String) = Command(
    MIRROR_PARTS,
    Language.spoken.mirrorParts(),
    category,
    Icons.Outlined.Flip,
    forSelection = true,
    available = { workspace -> workspace.front?.partsToPattern() != null },
) { workspace -> workspace.front?.mirrorParts() }

const val PATTERN_PARTS = "part.pattern"
const val MIRROR_PARTS = "part.mirror"
private val MIRROR: String get() = Language.spoken.mirror()

// How far past the parts a new mirror's plane lies, for their width.
private const val MIRROR_CLEAR = 0.25
private val PATTERN: String get() = Language.spoken.pattern()
private const val COUNT = 3
