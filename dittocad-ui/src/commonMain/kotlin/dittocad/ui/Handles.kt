package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.frameOn
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.math.sign

/**
 * A handle on the model that drags one size of a definition: drawn at [at], on the face it moves, and dragged along
 * [direction], the way the size grows. [length] is the size now. Where its number can be dragged, [drag] is how: the
 * number written as the new length, or the parameter it names set to it, so a size given by a parameter keeps it.
 * Where it is given by a formula, [drag] is null and [why] says so: the formula is the user's, kept as written.
 */
class Handle(val field: SizeField, val at: Vec3, val direction: Vec3, val length: Double, val drag: ((Double) -> Drag)?, val why: String?) {
    /** The same handle drawn at [point]. */
    fun movedTo(point: Vec3) = Handle(field, point, direction, length, drag, why)
}

/** What one step of a drag sets: a feature's number, or a parameter. */
sealed interface Drag {
    data class Number(val field: SizeField, val expression: String) : Drag

    data class Parameter(val name: String, val expression: String) : Drag
}

/**
 * The handles of [feature]'s sizes, where it is an extrusion whose numbers all evaluate: its distance at the middle of
 * the end it sweeps to, a rectangle's width and height on the sides they move, a circle's radius on its side. A
 * sketched extrusion has its distance's handle, over the middle of its sketch.
 */
fun handlesOf(feature: Feature, parameters: Map<String, Quantity>, sketches: Map<FeatureId, SolvedSketch>): List<Handle> {
    val extrude = feature.definition as? FeatureDefinition.Extrude ?: return emptyList()
    val sizes = Sizes(parameters)
    val distance = sizes.length(extrude.distance) ?: return emptyList()
    val (frame, middle) = placementOf(extrude, sizes, sketches) ?: return emptyList()
    val sweep = frame.z * distance
    val ends = sizes.handle(SizeField.DISTANCE, extrude.distance, middle + sweep, frame.z * sign(distance), abs(distance))
    return profileHandles(extrude.profile, frame, sweep * HALF, sizes) + ends
}

/** The lengths a definition's numbers come to with [parameters], and the handles that drag them. */
private class Sizes(val parameters: Map<String, Quantity>) {
    fun length(expression: String): Double? =
        evaluateExpression(expression, parameters).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }?.value

    fun handle(field: SizeField, expression: String, at: Vec3, direction: Vec3, size: Double): Handle {
        val written = sign(length(expression) ?: 1.0)
        return Handle(field, at, direction, size, dragOf(field, expression, parameters, written), whyFixed(expression, parameters))
    }
}

/** Where an extrusion's profile is: the frame it is drawn in, and the middle of what it sweeps. */
private fun placementOf(extrude: FeatureDefinition.Extrude, sizes: Sizes, sketches: Map<FeatureId, SolvedSketch>): Pair<Frame, Vec3>? {
    val profile = extrude.profile
    if (profile is ProfileDefinition.Sketched) return sketches[profile.sketch]?.let { it.frame to lifted(it.frame, middleOf(it)) }
    val origin = extrude.origin.map { sizes.length(it) ?: return null }.let { (x, y, z) -> Vec3(x, y, z) }
    val frame = frameOn(extrude.plane, origin)
    val middle = when (profile) {
        is ProfileDefinition.Rectangle -> sizes.length(profile.width)?.let { w ->
            sizes.length(profile.height)?.let { h -> origin + frame.x * (w * HALF) + frame.y * (h * HALF) }
        }
        else -> origin
    }
    return middle?.let { frame to it }
}

/** A rectangle's width and height on the middles of the sides they move, a circle's radius on its side. */
private fun profileHandles(profile: ProfileDefinition, frame: Frame, halfway: Vec3, sizes: Sizes): List<Handle> = when (profile) {
    is ProfileDefinition.Rectangle -> {
        val width = sizes.length(profile.width)
        val height = sizes.length(profile.height)
        if (width == null || height == null) {
            emptyList()
        } else {
            listOf(
                sizes.handle(
                    SizeField.WIDTH,
                    profile.width,
                    frame.origin + frame.x * width + frame.y * (height * HALF) + halfway,
                    frame.x,
                    width,
                ),
                sizes.handle(
                    SizeField.HEIGHT,
                    profile.height,
                    frame.origin + frame.y * height + frame.x * (width * HALF) + halfway,
                    frame.y,
                    height,
                ),
            )
        }
    }
    is ProfileDefinition.Circle -> sizes.length(profile.radius)?.let { radius ->
        listOf(sizes.handle(SizeField.RADIUS, profile.radius, frame.origin + frame.x * radius + halfway, frame.x, radius))
    }.orEmpty()
    is ProfileDefinition.Sketched -> emptyList()
}

/**
 * How dragging a number written as [expression] sets it: a number is written anew, a parameter's name sets the
 * parameter, both to a length of the same [sign]; null for a formula.
 */
private fun dragOf(field: SizeField, expression: String, parameters: Map<String, Quantity>, sign: Double): ((Double) -> Drag)? {
    val typed = expression.trim()
    return when {
        typed in parameters -> { length -> Drag.Parameter(typed, startingSize(sign * length)) }
        evaluateExpression(typed, emptyMap()).valueOrNull() != null -> { length -> Drag.Number(field, startingSize(sign * length)) }
        else -> null
    }
}

private fun whyFixed(expression: String, parameters: Map<String, Quantity>): String? {
    val typed = expression.trim()
    val draggable = typed in parameters || evaluateExpression(typed, emptyMap()).valueOrNull() != null
    return if (draggable) null else "Set by $typed: edit the formula to change it"
}

/**
 * The handles among [handles] that move [face]: those whose size moves the plane or the surface [face] lies on, along
 * its normal, as a push or a pull. Each is drawn on the face: where it is, or where it falls in a hole the features
 * after it made, on the middle of the triangle of [mesh] nearest it.
 */
fun handlesMoving(face: FaceKey, handles: List<Handle>, mesh: FaceMesh?): List<Handle> = handles.mapNotNull { handle ->
    val surface = face.face.surface
    val moves = abs(surface.signedDistance(handle.at)) <= ON_FACE &&
        abs(surface.normal(surface.parameters(handle.at)) dot handle.direction) >= ALONG_NORMAL
    when {
        !moves -> null
        face.face.locate(handle.at, Tolerance.DEFAULT) != Containment.OUTSIDE -> handle
        else -> mesh?.let { nearestMiddle(it, handle.at) }?.let(handle::movedTo)
    }
}

/** The middle of [mesh]'s triangle whose middle is nearest [point]. */
private fun nearestMiddle(mesh: FaceMesh, point: Vec3): Vec3? = (mesh.triangles.indices step CORNERS).map { t ->
    (mesh.positions[mesh.triangles[t]] + mesh.positions[mesh.triangles[t + 1]] + mesh.positions[mesh.triangles[t + 2]]) / CORNERS.toDouble()
}.minByOrNull { it.distanceTo(point) }

/**
 * [length] rounded to the step a pointer can place at [millimetresPerPixel]: the finest of 1, 2 and 5 times a power of
 * ten that moves the handle a few pixels, so a drag lands on round sizes, never shorter than the step.
 */
fun snapped(length: Double, millimetresPerPixel: Double): Double {
    val wanted = millimetresPerPixel * SNAP_PIXELS
    val step = STEPS.firstOrNull { it >= wanted } ?: STEPS.last()
    return (kotlin.math.round(length / step) * step).coerceAtLeast(step)
}

private const val HALF = 0.5
private const val CORNERS = 3

// How near a handle must be to a face's surface to be on it, and how square to the face it must move.
private const val ON_FACE = 1e-6
private const val ALONG_NORMAL = 0.999

// A drag snaps to steps that move the handle at least this many pixels.
private const val SNAP_PIXELS = 4.0
private val STEPS = listOf(0.01, 0.02, 0.05, 0.1, 0.2, 0.5, 1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0, 200.0, 500.0, 1000.0)
