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
 * A handle on the model that moves one face of a feature: drawn at [at], on the face, and dragged along [direction],
 * the way the face moves out. [name] says what it moves; [length] is the size it shows, which grows as it is dragged
 * out. [moves] says what dragging it changes. A radius's handle has the [axis] it grows from, a point on it and its
 * direction. A handle on a [start] side moves the feature's origin with its size, so the far side stays put.
 */
class Handle(
    val name: String,
    val at: Vec3,
    val direction: Vec3,
    val length: Double,
    val moves: Moves,
    val axis: Pair<Vec3, Vec3>? = null,
    val start: Boolean = false,
) {
    /** Whether it drags; one that does not says why in [why]. */
    val drags: Boolean get() = moves is Moves.Numbers

    val why: String? get() = (moves as? Moves.Not)?.why

    /**
     * What dragging it to [length] changes: each number moved by its share of the change from [Handle.length], written
     * by [write], to the hundredth unless it says otherwise; null where it does not drag.
     */
    fun drag(length: Double, write: (Double) -> String = ::startingSize): List<Change>? = (moves as? Moves.Numbers)?.terms?.map { term ->
        Change(term.number, write(term.value + term.perMillimetre * (length - this.length)))
    }

    /** The size that brings this handle's face to [point]: along its direction, or for a radius, out from its axis. */
    fun lengthReaching(point: Vec3): Double = axis?.let { (on, along) ->
        val offset = point - on
        (offset - along * (offset dot along)).length
    } ?: (length + ((point - at) dot direction))

    /** The same handle standing at [point], pointing [towards]. */
    fun movedTo(point: Vec3, towards: Vec3 = direction) = Handle(name, point, towards, length, moves, axis, start)
}

/** What dragging a handle changes: [Numbers], or nothing, for the reason [Not] gives. */
sealed interface Moves {
    data class Numbers(val terms: List<Term>) : Moves

    data class Not(val why: String) : Moves
}

/** One [number] a drag changes: its [value] now, and how much it changes for each millimetre the handle moves out. */
data class Term(val number: Target, val value: Double, val perMillimetre: Double)

/** A number of a feature's definition, or the parameter that gives it. */
sealed interface Target {
    data class Size(val field: SizeField) : Target

    /** Coordinate [axis], 0 to 2, of an extrusion's origin. */
    data class Origin(val axis: Int) : Target

    data class Parameter(val name: String) : Target
}

/** One number set by a drag, to [expression]. */
data class Change(val number: Target, val expression: String)

/**
 * The handles of [feature]'s faces, where it is an extrusion whose numbers all evaluate: the end it sweeps to, which
 * its distance moves, and the start, which its origin and distance move together; a rectangle's sides, its far sides by
 * its width and height, its near ones by its origin with them; a circle's side by its radius, on the side that faces a
 * viewer looking from [facing]. A sketched extrusion's end moves by its distance; its start is its sketch's.
 */
fun handlesOf(feature: Feature, parameters: Map<String, Quantity>, sketches: Map<FeatureId, SolvedSketch>, facing: Vec3): List<Handle> {
    val extrude = feature.definition as? FeatureDefinition.Extrude ?: return emptyList()
    val numbers = Numbers(extrude, parameters)
    val distance = numbers.length(extrude.distance) ?: return emptyList()
    val (frame, middle) = placementOf(extrude, numbers, sketches) ?: return emptyList()
    val sweep = frame.z * distance
    val out = frame.z * sign(distance)
    val end = numbers.handle(
        HandleName.DISTANCE,
        middle + sweep,
        out,
        abs(distance),
        listOf(numbers.size(SizeField.DISTANCE, sign(distance))),
    )
    val start = if (extrude.profile is ProfileDefinition.Sketched) {
        Handle(
            HandleName.START,
            middle,
            -out,
            abs(distance),
            Moves.Not("It starts on its sketch: move the sketch to move it"),
            start = true,
        )
    } else {
        numbers.handle(
            HandleName.START,
            middle,
            -out,
            abs(distance),
            listOf(numbers.size(SizeField.DISTANCE, sign(distance))) + numbers.origin(-out),
            true,
        )
    }
    // A radius drags from any side: from the one the viewer sees, or along the plane's x seen square on.
    val seen = (facing - frame.z * (facing dot frame.z)).takeIf { it.length > SIDE_ON }?.normalized() ?: frame.x
    return Profile(frame, sweep * HALF, seen, numbers).handles(extrude.profile) + end + start
}

/** An extrusion's numbers with [parameters]: what each comes to, and what dragging it changes. */
private class Numbers(val extrude: FeatureDefinition.Extrude, val parameters: Map<String, Quantity>) {
    fun length(expression: String): Double? =
        evaluateExpression(expression, parameters).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }?.value

    /** [field]'s number, growing by [perMillimetre] as the handle moves out. */
    fun size(field: SizeField, perMillimetre: Double): Term? = term(Target.Size(field), expressionOf(field), perMillimetre)

    /** The origin's coordinates that move with a side moving out along [out]. */
    fun origin(out: Vec3): List<Term?> = (0 until AXES).filter { abs(out.axis(it)) > SIDE_ON }.map { axis ->
        term(Target.Origin(axis), extrude.origin[axis], out.axis(axis))
    }

    fun handle(
        name: String,
        at: Vec3,
        out: Vec3,
        size: Double,
        terms: List<Term?>,
        start: Boolean = false,
        axis: Pair<Vec3, Vec3>? = null,
    ): Handle {
        val formula = terms.indexOfFirst { it == null }
        val moves = if (formula < 0) Moves.Numbers(terms.filterNotNull()) else Moves.Not(FORMULA)
        return Handle(name, at, out, size, moves, axis, start)
    }

    /** A term for the number written as [expression]: the parameter it names, the number itself, or null for a formula. */
    private fun term(number: Target, expression: String, perMillimetre: Double): Term? {
        val typed = expression.trim()
        val value = length(typed) ?: return null
        return when {
            typed in parameters -> Term(Target.Parameter(typed), value, perMillimetre)
            evaluateExpression(typed, emptyMap()).valueOrNull() != null -> Term(number, value, perMillimetre)
            else -> null
        }
    }

    private fun expressionOf(field: SizeField): String = when (field) {
        SizeField.DISTANCE -> extrude.distance
        SizeField.WIDTH -> (extrude.profile as ProfileDefinition.Rectangle).width
        SizeField.HEIGHT -> (extrude.profile as ProfileDefinition.Rectangle).height
        SizeField.RADIUS -> (extrude.profile as ProfileDefinition.Circle).radius
    }
}

/** A profile drawn in [frame], the handles of its sides placed [halfway] along the sweep, a circle's on its [seen] side. */
private class Profile(val frame: Frame, val halfway: Vec3, val seen: Vec3, val numbers: Numbers) {
    fun handles(profile: ProfileDefinition): List<Handle> = when (profile) {
        is ProfileDefinition.Rectangle -> rectangle(numbers.length(profile.width), numbers.length(profile.height))
        is ProfileDefinition.Circle -> numbers.length(profile.radius)?.let { radius ->
            val terms = listOf(numbers.size(SizeField.RADIUS, 1.0))
            listOf(
                numbers.handle(
                    HandleName.RADIUS,
                    frame.origin + seen * radius + halfway,
                    seen,
                    radius,
                    terms,
                    axis =
                    frame.origin to frame.z,
                ),
            )
        }.orEmpty()
        is ProfileDefinition.Sketched -> emptyList()
    }

    private fun rectangle(width: Double?, height: Double?): List<Handle> {
        if (width == null || height == null) return emptyList()
        val (x, y, o) = Triple(frame.x, frame.y, frame.origin)
        val widthTerm = numbers.size(SizeField.WIDTH, 1.0)
        val heightTerm = numbers.size(SizeField.HEIGHT, 1.0)
        return listOf(
            numbers.handle(HandleName.WIDTH, o + x * width + y * (height * HALF) + halfway, x, width, listOf(widthTerm)),
            numbers.handle(HandleName.HEIGHT, o + y * height + x * (width * HALF) + halfway, y, height, listOf(heightTerm)),
            numbers.handle(
                HandleName.WIDTH_START,
                o + y * (height * HALF) + halfway,
                -x,
                width,
                listOf(widthTerm) + numbers.origin(-x),
                true,
            ),
            numbers.handle(
                HandleName.HEIGHT_START,
                o + x * (width * HALF) + halfway,
                -y,
                height,
                listOf(heightTerm) + numbers.origin(-y),
                true,
            ),
        )
    }
}

/** Where an extrusion's profile is: the frame it is drawn in, and the middle of what it sweeps. */
private fun placementOf(extrude: FeatureDefinition.Extrude, numbers: Numbers, sketches: Map<FeatureId, SolvedSketch>): Pair<Frame, Vec3>? {
    val profile = extrude.profile
    if (profile is ProfileDefinition.Sketched) return sketches[profile.sketch]?.let { it.frame to lifted(it.frame, middleOf(it)) }
    val origin = extrude.origin.map { numbers.length(it) ?: return null }.let { (x, y, z) -> Vec3(x, y, z) }
    val frame = frameOn(extrude.plane, origin)
    val middle = when (profile) {
        is ProfileDefinition.Rectangle -> numbers.length(profile.width)?.let { w ->
            numbers.length(profile.height)?.let { h -> origin + frame.x * (w * HALF) + frame.y * (h * HALF) }
        }
        else -> origin
    }
    return middle?.let { frame to it }
}

/**
 * The handles among [handles] that move [face]: those that move the plane or the surface [face] lies on, along its
 * normal, as a push or a pull. Each stands on the middle of the face as [mesh] shows it, square to the face there,
 * pointing the way the face moves out; without a mesh, where it is.
 */
fun handlesMoving(face: FaceKey, handles: List<Handle>, mesh: FaceMesh?): List<Handle> = handles.mapNotNull { handle ->
    val surface = face.face.surface
    val normal = surface.normal(surface.parameters(handle.at))
    val moves = abs(surface.signedDistance(handle.at)) <= ON_FACE && abs(normal dot handle.direction) >= ALONG_NORMAL
    val middle = mesh?.let(::middleOf)?.let { surface.point(surface.parameters(it)) }
    when {
        !moves -> null
        middle == null -> handle.takeIf { face.face.locate(it.at, Tolerance.DEFAULT) != Containment.OUTSIDE }
        else -> handle.movedTo(middle, surface.normal(surface.parameters(middle)) * sign(normal dot handle.direction))
    }
}

/**
 * A handle for [face] that does not drag, standing on its middle as [mesh] shows it, saying [why]: where nothing can
 * move the face yet, the user sees so, and why, where they would look for a handle.
 */
fun handleNotMoving(face: FaceKey, mesh: FaceMesh, why: String): Handle? {
    val surface = face.face.surface
    val middle = middleOf(mesh)?.let { surface.point(surface.parameters(it)) } ?: return null
    val out = surface.normal(surface.parameters(middle)) * (if (face.face.forward) 1.0 else -1.0)
    return Handle(HandleName.FACE, middle, out, 0.0, Moves.Not(why))
}

/** The middle of a face's mesh: the middle of its triangle nearest its centre of area, so it is on the face itself. */
private fun middleOf(mesh: FaceMesh): Vec3? {
    val triangles = (mesh.triangles.indices step CORNERS).map { t ->
        Triple(mesh.positions[mesh.triangles[t]], mesh.positions[mesh.triangles[t + 1]], mesh.positions[mesh.triangles[t + 2]])
    }
    val area = triangles.sumOf { (a, b, c) -> ((b - a) cross (c - a)).length }
    if (area == 0.0) return null
    val centre = triangles.fold(Vec3.ZERO) { sum, (a, b, c) -> sum + (a + b + c) * (((b - a) cross (c - a)).length / (CORNERS * area)) }
    return triangles.map { (a, b, c) -> (a + b + c) / CORNERS.toDouble() }.minByOrNull { it.distanceTo(centre) }
}

/**
 * How a drag snaps, as keys held say: to round steps for the zoom; to large steps, ten times those; or not at all, to
 * the hundredth a size is written to.
 */
enum class Snap { ZOOM, LARGE, NONE }

/**
 * The step a drag snaps to at [millimetresPerPixel]: the finest of 1, 2 and 5 times a power of ten that moves the
 * handle a few pixels, ten times that for large steps, or the finest step for none.
 */
fun stepFor(millimetresPerPixel: Double, snap: Snap = Snap.ZOOM): Double {
    val zoom = STEPS.indexOfFirst { it >= millimetresPerPixel * SNAP_PIXELS }.let { if (it < 0) STEPS.lastIndex else it }
    val index = when (snap) {
        Snap.ZOOM -> zoom
        Snap.LARGE -> zoom + DECADE
        Snap.NONE -> 0
    }
    return STEPS[index.coerceIn(0, STEPS.lastIndex)]
}

/** [length] rounded to a whole number of [step]s, never shorter than one step. */
fun snapped(length: Double, step: Double): Double = (kotlin.math.round(length / step) * step).coerceAtLeast(step)

private fun Vec3.axis(axis: Int): Double = when (axis) {
    0 -> x
    1 -> y
    else -> z
}

/** What each handle is called, by what it moves. */
object HandleName {
    const val DISTANCE = "Distance"
    const val START = "Start"
    const val WIDTH = "Width"
    const val HEIGHT = "Height"
    const val WIDTH_START = "Width from the start"
    const val HEIGHT_START = "Height from the start"
    const val RADIUS = "Radius"
    const val FACE = "Face"
}

private const val FORMULA = "A formula sets it: edit the formula to change it"
private const val HALF = 0.5
private const val AXES = 3

// A view this close to square on a profile's plane sees no side of a circle in particular.
private const val SIDE_ON = 1e-6

// Steps come three to a decade: 1, 2 and 5.
private const val DECADE = 3
private const val CORNERS = 3

// How near a handle must be to a face's surface to be on it, and how square to the face it must move.
private const val ON_FACE = 1e-6
private const val ALONG_NORMAL = 0.999

// A drag snaps to steps that move the handle at least this many pixels.
private const val SNAP_PIXELS = 4.0
private val STEPS = listOf(0.01, 0.02, 0.05, 0.1, 0.2, 0.5, 1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0, 200.0, 500.0, 1000.0)
