package dittocad.ui

import dittocad.code.ControlValue
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import dittocad.model.document.BlendFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.makerOf
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.math.abs

/** Which sizes a picked face shows where no definition drives them: its main ones, or each edge's own. */
enum class FaceSizes { OVERALL, EVERY_EDGE }

/**
 * A flat face's main sizes, measured on its own edges, never a size of what it came from. Its straight edges are
 * grouped by the way they run and its arcs by their circle; each group counts for as much of the outline as it takes,
 * a straight group by its longest edge, a circle by its arcs' length. The two groups that count for most are its main
 * sizes, however much shorter the second is: usually its two ways across, one where it is round. A straight one is
 * drawn on its longest edge, set off outwards in the face's plane, where [over] ranks its line best, then higher on
 * the screen, [up]. Null for a face that is not flat.
 */
fun mainSizes(key: FaceKey, over: (Vec3) -> Over, up: Vec3, notation: Notation): List<Annotation>? =
    mainGroups(key, notation)?.map { best(it.options, over, up, emptySet()) }

/**
 * Several picked faces' main sizes: each face's, but one for each size two of them share by an edge, which is then
 * drawn on that shared edge where the score allows.
 */
fun mainSizesOf(faces: List<FaceKey>, over: (Vec3) -> Over, up: Vec3, notation: Notation): List<Annotation> {
    val shared = faces.flatMap { it.face.edges.distinct() }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    val merged = mutableListOf<MainSize>()
    faces.flatMap { mainGroups(it, notation).orEmpty() }.forEach { group ->
        val same = merged.indexOfFirst { kept -> kept.options.any { (edge, _) -> edge != null && group.options.any { it.first === edge } } }
        if (same < 0) merged += group else merged[same] = MainSize(merged[same].counts, merged[same].options + group.options)
    }
    return merged.map { best(it.options, over, up, shared) }
}

/** One of a face's main sizes: how much of its outline it counts for, and each edge it can be drawn on with its size there. */
private class MainSize(val counts: Double, val options: List<Pair<Edge?, Annotation>>)

/** [key]'s main sizes, before each is given its place; null for a face that is not flat. */
private fun mainGroups(key: FaceKey, notation: Notation): List<MainSize>? {
    val face = key.face
    val plane = face.surface as? Plane ?: return null
    val straight = face.edges.filter { it.curve is Line }.groupBy { edge ->
        val along = (edge.endVertex.position - edge.startVertex.position).normalized()
        face.edges.filter { it.curve is Line }.map { (it.endVertex.position - it.startVertex.position).normalized() }
            .first { abs(abs(it dot along) - 1) <= PARALLEL }.let { if (it.x + it.y + it.z < 0) -it else it }.rounded()
    }.values.map { group ->
        val longest = group.maxOf(::chordOf)
        val options = group.filter { abs(chordOf(it) - longest) <= longest * SAME }.map { edge ->
            edge to Annotation.Span(
                edge.startVertex.position,
                edge.endVertex.position,
                outward(face, plane, edge),
                notation.length(longest),
                normal = face.normalAt(edge.midpoint),
            )
        }
        MainSize(longest, options)
    }
    val round = face.edges.filter { it.curve is Circle }.groupBy { (it.curve as Circle).let { c -> c.frame.origin.rounded() to c.radius } }
        .values.map { arcs ->
            val circle = arcs.first().curve as Circle
            val sweep = arcs.sumOf { if (it.isClosed) 2 * PI else it.end - it.start }
            val size: Annotation = if (arcs.any { it.isClosed }) {
                val across = circle.frame.x * circle.radius
                Annotation.Span(
                    circle.frame.origin - across,
                    circle.frame.origin + across,
                    null,
                    "\u2300 ${notation.length(2 * circle.radius)}",
                )
            } else {
                Annotation.Radius(circle.frame.origin, arcs.maxBy { it.end - it.start }.midpoint, "R ${notation.length(circle.radius)}")
            }
            MainSize(circle.radius * sweep, listOf(null to size))
        }
    return (straight + round).sortedByDescending { it.counts }.take(MOST)
}

/**
 * Of [options], the place a size goes: the highest score, made of what its line would be drawn over, as [over] ranks
 * it, counting most; whether its edge is one of [shared], picked faces' common edges, next; then how far up the screen,
 * [up], it is set off.
 */
private fun best(options: List<Pair<Edge?, Annotation>>, over: (Vec3) -> Over, up: Vec3, shared: Set<Edge>): Annotation =
    options.maxBy { (edge, size) -> placeScore(size, over, up) + (if (edge != null && edge in shared) SHARED_WEIGHT else 0.0) }.second

/** What a size's place is worth for what its line is drawn over and how far up the screen it is set off. */
private fun placeScore(size: Annotation, over: (Vec3) -> Over, up: Vec3): Double {
    val span = size as? Annotation.Span
    val away = span?.away ?: return 0.0
    val beyond = (span.from + span.to) * HALF + away * (span.from.distanceTo(span.to) * BEYOND_SHARE)
    return over(beyond).rank * OVER_WEIGHT + (away dot up)
}

/** The way out of flat [face] across [edge], in its [plane]. */
private fun outward(face: Face, plane: Plane, edge: Edge): Vec3 {
    val across = ((edge.endVertex.position - edge.startVertex.position) cross plane.frame.z).normalized()
    val probe = edge.midpoint + across * (chordOf(edge) * PROBE)
    return if (face.locate(probe, Tolerance.DEFAULT) == Containment.OUTSIDE) across else -across
}

private fun chordOf(edge: Edge) = edge.startVertex.position.distanceTo(edge.endVertex.position)

// A direction or a point rounded so that the same one, worked out twice, is one key.
private fun Vec3.rounded() = Vec3(round(x), round(y), round(z))

private fun round(value: Double) = kotlin.math.round(value / KEY) * KEY

private const val HALF = 0.5

// A size on an edge picked faces share is worth this much more: enough to outweigh one step of what it is drawn over.
private const val SHARED_WEIGHT = 15.0

// Edges this near parallel run one way; lengths this near, as a share, are one length.
private const val PARALLEL = 1e-9
private const val SAME = 1e-9

// A face has at most this many main sizes.
private const val MOST = 2

// How far across an edge, as a share of its length, its outside is looked for; how finely keys are rounded.
private const val PROBE = 1e-3
private const val KEY = 1e-6

/** Whether [point] is on [face]: on its surface, and within its bounds. */
internal fun onFaceOf(face: FaceKey): (Vec3) -> Boolean = { point ->
    abs(face.face.surface.signedDistance(point)) <= ON_FACE && face.face.locate(point, Tolerance.DEFAULT) != Containment.OUTSIDE
}

/** Whether size [a] measures what span [b] does: as long, the same way. */
internal fun sameSize(a: Annotation, b: Annotation.Span): Boolean {
    val span = a as? Annotation.Span ?: return false
    val (one, other) = (span.to - span.from) to (b.to - b.from)
    return abs(one.length - other.length) <= SAME * maxOf(1.0, other.length) && (one.normalized() cross other.normalized()).length <= SAME
}

/** Sets the number [size] stands for, of extrusion [feature], or the literal of code volume [feature]'s script, to [expression]. */
internal fun Session.setDrivenSize(feature: FeatureId, size: DrivenSize, expression: String) {
    size.control?.let { control ->
        ControlValue.parse(expression)?.let { setControl(feature, control, it) }
        return
    }
    update(feature) {
        val target = HandleName.ORIGIN.indexOf(size.label).takeIf { it >= 0 }?.let(Target::Origin)
            ?: Target.Size(SizeField.entries.first { field -> field.label == size.label })
        it.copy(definition = it.definition.withNumber(target, expression))
    }
}

/**
 * What a picked face's inspector edits: its own main sizes, a face's width and height, each with the number of its
 * feature that drives it, where one does; measured, where none does. Its area is not one of them.
 */
fun Session.faceSizeFields(face: FaceKey): List<Pair<Annotation, DrivenSize?>> {
    val feature = part.featureOrNull(makerOf(face.face.name))
    val driven = feature?.let {
        drivenSizes(
            it,
            evaluation.parameters.inScope,
            view.camera,
            onFaceOf(face),
            scene = view.shown,
            scope = evaluation.offsetOf(it.element),
        )
    }.orEmpty()
    // A curved face's sizes are those of its feature that lie on it: a cylinder's radius and height.
    val own = mainSizes(face, { Over.AIR }, view.camera.up, Units.shown) ?: return driven.map { it.annotation to it }
    // A blend's face: the blend's size, then the face's own sizes it does not stand for.
    if (feature?.definition is BlendFeature) {
        return driven.map { it.annotation to it } +
            own.filterNot { size -> driven.any { standsFor(it.annotation, size) } }.map { it to null }
    }
    return own.map { size -> size to (size as? Annotation.Span)?.let { span -> driven.firstOrNull { sameSize(it.annotation, span) } } }
}

// How near a face's surface a point must be to be on it.
private const val ON_FACE = 1e-6
