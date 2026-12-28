package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.viewport.Annotation
import dittocad.viewport.MeshPlacing
import dittocad.viewport.Scene
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The sizes [feature], a pattern, has, with [parameters]' values, as each view sees what it made in [scene]: how many it
 * holds with its source, beside its last copy; along an axis, its spacing, from a point of the source to the same
 * point of the first copy, the one highest on the screen; round an axis, its angle, an arc about the axis from that
 * point of the source round to the last copy, a whole turn a whole circle; along a path, the distance it spreads over
 * where it has one, beside the last copy. None where its numbers do not evaluate or none of its copies is in the scene.
 */
internal fun repeatSizes(feature: Feature, parameters: Map<String, Quantity>, scene: Scene): ByView<List<DrivenSize>> {
    val pattern = feature.definition as? PatternFeature ?: return unturned(emptyList())
    val counted = quantityOf(pattern.count, parameters, Dimension.NONE) ?: return unturned(emptyList())
    val count = counted.value.toInt().takeIf { it >= 2 } ?: return unturned(emptyList())
    val copies = Copies(feature, scene, count)
    if (copies.first.isEmpty()) return unturned(emptyList())
    val countSize = DrivenSize(
        SizeField.COUNT.label,
        pattern.count,
        Annotation.Note(copies.lastMiddle, sizeLabel(pattern.count, counted), beside = true),
        dimension = Dimension.NONE,
    )
    val placed: ByView<DrivenSize?> = when (val placement = pattern.placement) {
        is Placement.Along -> quantityOf(placement.spacing, parameters, Dimension.LENGTH)?.let { spacingSize(placement, it, copies) }
        is Placement.Around -> quantityOf(placement.angle, parameters, Dimension.ANGLE)?.let {
            angleSize(placement, it, parameters, copies)
        }
        is Placement.Path -> placement.distance?.let { written ->
            quantityOf(written, parameters, Dimension.LENGTH)?.let { distance ->
                val text = sizeLabel(written, distance)
                ByView { view ->
                    DrivenSize(SizeField.DISTANCE.label, written, Annotation.Note(copies.highest(copies.last, view), text, beside = true))
                }
            }
        }
    } ?: unturned(null)
    return placed.map { listOfNotNull(it, countSize) }
}

/** What a pattern, [feature], made in [scene]: the points of its first copy and of its last, the [count]th. */
private class Copies(private val feature: Feature, private val scene: Scene, val count: Int) {
    // Where each copy is drawn: a copy is its source's solid plus its place, its mesh standing where the solid does.
    @OptIn(MeshPlacing::class)
    private fun copy(place: Int) = scene.bodies.flatMap { body ->
        body.mesh.faces.filter { it.face.name.value.startsWith("${feature.id.value}.$place.") }.flatMap { it.positions.map(body::placed) }
    }

    val first = copy(FIRST_COPY)
    val last = copy(count).ifEmpty { first }
    val lastMiddle: Vec3 get() = last.fold(Vec3.ZERO) { sum, point -> sum + point } / last.size.toDouble()
    val firstMiddle: Vec3 get() = first.fold(Vec3.ZERO) { sum, point -> sum + point } / first.size.toDouble()

    /** Which way the copies go, read off them: from the source to the first copy ([firstStepOf]), else from the first to the last. */
    fun way(): Vec3? = (feature.definition as? PatternFeature)?.let { firstStepOf(scene, feature.id, it.source) }
        ?: (lastMiddle - firstMiddle).takeIf { count > 2 && it.length > 0.0 }?.normalized()

    /** The one of [points] highest on the screen of [view]. */
    fun highest(points: List<Vec3>, view: SizeView): Vec3 = points.maxBy { it dot view.camera.up }
}

/** A pattern's [spacing] along its axis, from a point of the source to the same point of the first copy, set off upwards. */
private fun spacingSize(placement: Placement.Along, spacing: Quantity, copies: Copies): ByView<DrivenSize?>? {
    // Along a line on the model, the way the copies go is read off them: from the first to the last.
    val step = if (placement.along == null) {
        directionOf(placement.axis) * spacing.value
    } else {
        copies.way()?.times(abs(spacing.value)) ?: return null
    }
    val text = sizeLabel(placement.spacing, spacing)
    return ByView { view ->
        val at = copies.highest(copies.first, view)
        val up = view.camera.up
        val square = (up - step * ((up dot step) / (step dot step))).takeIf { it.length > 0.0 }?.normalized()
        DrivenSize(SizeField.SPACING.label, placement.spacing, Annotation.Span(at - step, at, square, text))
    }
}

/**
 * A pattern's [angle] round its axis: an arc from a point of the source round to the same point of the last copy, a
 * whole turn a whole circle; null where its axis's place does not evaluate or the point is on the axis.
 */
private fun angleSize(
    placement: Placement.Around,
    angle: Quantity,
    parameters: Map<String, Quantity>,
    copies: Copies,
): ByView<DrivenSize?>? {
    val origin = placement.origin.map { quantityOf(it, parameters, Dimension.LENGTH)?.value }.takeIf { null !in it }?.filterNotNull()
        ?: return null
    val along = directionOf(placement.axis)
    val axis = along * (if (angle.value < 0) -1.0 else 1.0)
    val turn = abs(angle.value).coerceAtMost(FULL_TURN)
    val whole = abs(turn - FULL_TURN) <= Tolerance.DEFAULT.angular
    // The first copy is a step round from the source: round a whole turn the copies share it, else the last ends it.
    val step = if (whole) turn / copies.count else turn / (copies.count - 1)
    val text = sizeLabel(placement.angle, angle)
    return ByView { view ->
        val point = copies.highest(copies.first, view)
        val out = (point - Vec3(origin[0], origin[1], origin[2])).let { it - along * (it dot along) }
        val radius = out.length.takeIf { it > 0.0 } ?: return@ByView null
        val reached = out / radius
        val from = reached * cos(step) - (axis cross reached) * sin(step)
        val to = if (whole) from else from * cos(turn) + (axis cross from) * sin(turn)
        DrivenSize(
            SizeField.ANGLE.label,
            placement.angle,
            Annotation.Angle(point - out, from, to, radius, text, about = axis),
            dimension = Dimension.ANGLE,
        )
    }
}

private fun directionOf(axis: Axis): Vec3 = when (axis) {
    Axis.X -> Vec3.X
    Axis.Y -> Vec3.Y
    Axis.Z -> Vec3.Z
}

/** [definition] with its number [field] stands for written as [expression]; as it was where it has no such number. */
internal fun PatternFeature.withSize(field: SizeField, expression: String): PatternFeature = when (field) {
    SizeField.COUNT -> copy(count = expression)
    SizeField.SPACING -> (placement as? Placement.Along)?.let { copy(placement = it.copy(spacing = expression)) } ?: this
    SizeField.ANGLE -> (placement as? Placement.Around)?.let { copy(placement = it.copy(angle = expression)) } ?: this
    SizeField.DISTANCE -> (placement as? Placement.Path)?.let { copy(placement = it.copy(distance = expression)) } ?: this
    SizeField.SECOND_DISTANCE, SizeField.WIDTH, SizeField.HEIGHT, SizeField.RADIUS, SizeField.THICKNESS, SizeField.PORTION,
    SizeField.DIAMETER, SizeField.SIDES,
    -> this
}

// The copies are numbered from the source, 1.
private const val FIRST_COPY = 2
private const val FULL_TURN = 2 * kotlin.math.PI

/**
 * Which way [pattern]'s first copy stands from its source, [source], as a unit direction: from the middle of the source's
 * own faces to the middle of the same faces of the copy, those that both show; null where none do, or they are not apart.
 * It needs no third copy, so a pattern of two along a line on the model has its spacing too.
 */
@OptIn(MeshPlacing::class)
internal fun firstStepOf(scene: Scene, pattern: FeatureId, source: FeatureId): Vec3? {
    // Each face's points where its body is drawn: a copy's mesh stands where its source's solid does.
    val faces = scene.bodies.flatMap { body -> body.mesh.faces.map { it.face.name.value to lazy { it.positions.map(body::placed) } } }
    val prefix = "${pattern.value}.$FIRST_COPY."
    val byName = faces.toMap()
    val pairs = faces.filter { it.first.startsWith("$prefix${source.value}.") }
        .mapNotNull { (name, copy) -> byName[name.removePrefix(prefix)]?.let { it to copy } }
    if (pairs.isEmpty()) return null
    fun middle(points: List<Vec3>) = points.fold(Vec3.ZERO, Vec3::plus) / points.size.toDouble()
    val step = middle(pairs.flatMap { it.second.value }) - middle(pairs.flatMap { it.first.value })
    return step.takeIf { it.length > Tolerance.DEFAULT.linear }?.normalized()
}
