package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.FrozenLoop
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.frameOn
import dittocad.model.evaluation.planeOf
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
    /** A way along its face, square to [direction], that its foot lines up with: the face's longest straight edge. */
    val lying: Vec3? = null,
    /** Whether it sets a position, which may be nothing or below, rather than a size, which may not. */
    val free: Boolean = false,
    /** For an arrow of the move handle at an origin, the model's axis it runs along, 0 to 2; null for any other. */
    val gizmoAxis: Int? = null,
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
    fun movedTo(point: Vec3, towards: Vec3 = direction, lying: Vec3? = this.lying) =
        Handle(name, point, towards, length, moves, axis, start, lying, free, gizmoAxis)
}

/**
 * A handle held: [handle] as it was pressed, the size it sets now, and how that snaps; with the move handle's square,
 * the other arrow it moves [across] with it.
 */
class LiveDrag(val handle: Handle, val length: Double, val snap: Snap, val across: LiveDrag? = null) {
    /** Where the size is measured from: the face's place at no size, back along the handle from where it was pressed. */
    val base: Vec3 get() = handle.at - handle.direction * handle.length

    /** Where the face is now. */
    val end: Vec3 get() = base + handle.direction * length

    /** How far the face has moved out since the handle was pressed; less than nothing where it moved in. */
    val change: Double get() = length - handle.length

    /** This and the arrows held with it, in order. */
    val all: List<LiveDrag> get() = listOf(this) + across?.all.orEmpty()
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

    /** Coordinate [axis], 0 to 2, of point [point] of a construction plane through three points. */
    data class Point(val point: Int, val axis: Int) : Target

    data class Parameter(val name: String) : Target

    /** A literal of a code volume's script, rewritten in place. */
    data class Control(val id: dittocad.code.ControlId) : Target

    /** The length sketch constraint [index] holds. */
    data class SketchSize(val index: Int) : Target

    /** Coordinate [axis], 0 or 1, of sketch point [point], in the sketch's plane. */
    data class SketchPoint(val point: dittocad.model.document.SketchPointId, val axis: Int) : Target

    /** The radius of the circle or arc [curve], where no constraint holds it. */
    data class SketchRadius(val curve: dittocad.model.document.SketchCurveId) : Target

    /** Number [inner] of another feature, [feature]: what a handle changes in the sketch it was made from. */
    data class Of(val feature: FeatureId, val inner: Target) : Target
}

/** One number set by a drag, to [expression]. */
data class Change(val number: Target, val expression: String)

/**
 * The handles of [feature]'s faces, where it is an extrusion whose numbers all evaluate: the end it sweeps to, which
 * its distance moves, and the start, which its origin and distance move together; a rectangle's sides, its far sides by
 * its width and height, its near ones by its origin with them; a circle's side by its radius, at half the sweep's
 * height on the edge of the circle as seen, pointing out towards the screen's [right]. A sketched extrusion's end moves
 * by its distance; its start moves its sketch, [drawn] gives it, along its normal, its distance with it; each of its
 * walls moves what places it in the sketch ([wallHandles]). An extrusion of a face, linked or unlinked, stands on the
 * outline it swept, [swept] for a linked one as the last evaluation found it; its end moves by its distance, its start
 * is the face's.
 */
fun handlesOf(
    feature: Feature,
    parameters: Map<String, Quantity>,
    sketches: Map<FeatureId, SolvedSketch>,
    right: Vec3,
    swept: ProfileDefinition.Frozen? = null,
    drawn: (FeatureId) -> SketchDefinition? = { null },
): List<Handle> {
    val extrude = feature.definition as? FeatureDefinition.Extrude ?: return emptyList()
    val numbers = Numbers(extrude, parameters)
    val distance = numbers.length(extrude.distance) ?: return emptyList()
    val (frame, middle) = placementOf(extrude, numbers, sketches, swept) ?: return emptyList()
    val sweep = frame.z * distance
    val out = frame.z * sign(distance)
    // Its distance moves its end only where it runs its distance: without end, or up to a plane or a face, it does not.
    val runsItsDistance = extrude.extent == Extent.Distance
    val end = if (runsItsDistance) {
        numbers.handle(HandleName.DISTANCE, middle + sweep, out, abs(distance), listOf(numbers.size(SizeField.DISTANCE, sign(distance))))
    } else {
        Handle(HandleName.DISTANCE, middle + sweep, out, abs(distance), Moves.Not(NO_DISTANCE))
    }
    val sketched = (extrude.profile as? ProfileDefinition.Sketched)?.let { profile ->
        drawn(profile.sketch)?.let { SketchedProfile(profile.sketch, it, parameters) }?.let { it to profile }
    }
    val start = startOf(numbers, sketched?.first, frame, middle, distance)
    // A radius drags from any side: from the edge the screen's right points to, across the view, never at the eye.
    val seen = (right - frame.z * (right dot frame.z)).takeIf { it.length > SIDE_ON }?.normalized() ?: frame.x
    val walls = sketched?.let { (sketch, profile) ->
        sketches[profile.sketch]?.let { wallHandles(sketch, it, profile.regions, sweep * HALF, seen) }
    }.orEmpty()
    return Profile(frame, sweep * HALF, seen, numbers).handles(extrude.profile) + walls + end + start
}

/**
 * The handle on the start of the extrusion [numbers] are of, drawn at [middle], [distance] from its end: it moves with its distance, so its
 * end stays, by moving its own origin or its sketch, [sketched], in [frame]; one that starts on a face does not drag.
 */
private fun startOf(numbers: Numbers, sketched: SketchedProfile?, frame: Frame, middle: Vec3, distance: Double): Handle {
    val extrude = numbers.extrude
    val runsItsDistance = extrude.extent == Extent.Distance
    val out = frame.z * sign(distance)
    val startsOn = when (extrude.profile) {
        is ProfileDefinition.Sketched -> if (sketched == null) NO_SKETCH else null
        is ProfileDefinition.Face -> "It starts on the face it follows: move the face to move it"
        is ProfileDefinition.Frozen -> "It starts where its face was when it was unlinked"
        is ProfileDefinition.Rectangle, is ProfileDefinition.Circle -> if (runsItsDistance) null else NO_DISTANCE
    }
    if (startsOn != null) return Handle(HandleName.START, middle, -out, abs(distance), Moves.Not(startsOn), start = true)
    val moves = sketched?.let { sketchMoving(it, frame, -out) } ?: numbers.origin(-out)
    val distanceTerms = if (runsItsDistance) listOf(numbers.size(SizeField.DISTANCE, sign(distance))) else emptyList()
    return numbers.handle(HandleName.START, middle, -out, abs(distance), distanceTerms + moves, true)
}

/**
 * The terms that move [sketch], lying in [frame], along [out], square to its plane: the coordinate of its origin that
 * runs that way, in the model on a principal plane, else along the normal of the plane it is placed in.
 */
private fun sketchMoving(sketch: SketchedProfile, frame: Frame, out: Vec3): List<Term?> {
    val origin = sketch.definition.origin
    val principal = planeOf(sketch.definition, sketch.parameters) != null
    val axes = if (principal) (0 until AXES).filter { abs(out.axis(it)) > SIDE_ON } else listOf(AXES - 1)
    return axes.map { axis ->
        val along = if (principal) out.axis(axis) else out dot frame.z
        termOf(Target.Of(sketch.feature, Target.Origin(axis)), origin[axis], sketch.parameters, along)
    }
}

/** An extrusion's numbers with [parameters]: what each comes to, and what dragging it changes. */
private class Numbers(val extrude: FeatureDefinition.Extrude, val parameters: Map<String, Quantity>) {
    fun length(expression: String): Double? = lengthOf(expression, parameters)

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

    private fun term(number: Target, expression: String, perMillimetre: Double): Term? =
        termOf(number, expression, parameters, perMillimetre)

    private fun expressionOf(field: SizeField): String = when (field) {
        SizeField.DISTANCE -> extrude.distance
        SizeField.WIDTH -> (extrude.profile as ProfileDefinition.Rectangle).width
        SizeField.HEIGHT -> (extrude.profile as ProfileDefinition.Rectangle).height
        SizeField.RADIUS -> (extrude.profile as ProfileDefinition.Circle).radius
    }
}

/**
 * A term for [number], written as [expression], with [parameters]: the parameter it names, the number itself, or null
 * for a formula, which a drag cannot set.
 */
private fun termOf(number: Target, expression: String, parameters: Map<String, Quantity>, perMillimetre: Double): Term? {
    val typed = expression.trim()
    val value = lengthOf(typed, parameters) ?: return null
    return when {
        typed in parameters -> Term(Target.Parameter(typed), value, perMillimetre)
        evaluateExpression(typed, emptyMap()).valueOrNull() != null -> Term(number, value, perMillimetre)
        else -> null
    }
}

private fun lengthOf(expression: String, parameters: Map<String, Quantity>): Double? =
    evaluateExpression(expression, parameters).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }?.value

/**
 * The move handle at [feature]'s origin, with [parameters]: an arrow along each of the model's X, Y and Z from the
 * origin, each setting that coordinate of it as it is dragged, a position that may go to nothing or below. None where
 * the feature has no origin of its own ([originOf]) or one of its coordinates does not evaluate to a length; an arrow
 * whose coordinate a formula gives does not drag.
 */
fun originHandlesOf(feature: Feature, parameters: Map<String, Quantity>): List<Handle> {
    val written = originOf(feature.definition) ?: return emptyList()
    val values = written.map { lengthOf(it, parameters) ?: return emptyList() }
    val at = Vec3(values[0], values[1], values[2])
    val directions = listOf(Vec3.X, Vec3.Y, Vec3.Z)
    return movingAxesOf(feature.definition).map { axis ->
        val term = termOf(Target.Origin(axis), written[axis], parameters, 1.0)
        val moves = term?.let { Moves.Numbers(listOf(it)) } ?: Moves.Not(FORMULA)
        Handle(HandleName.ORIGIN[axis], at, directions[axis], values[axis], moves, free = true, gizmoAxis = axis)
    }
}

/**
 * The axes along which moving [definition]'s origin moves what it places: a construction plane only along its own
 * normal, a line only square to its axis, as moving it along itself moves nothing; a ray, whose start moves, a point,
 * and anything else, along all three.
 */
private fun movingAxesOf(definition: FeatureDefinition): List<Int> =
    when (val datum = (definition as? FeatureDefinition.Construction)?.datum) {
        is Datum.Plane -> listOf(normalAxisOf(datum.plane))
        is Datum.Line -> (0 until AXES).filter { it != datum.axis.ordinal || datum.runs != Direction.BOTH }
        else -> (0 until AXES).toList()
    }

/** The model's axis square to [plane]. */
private fun normalAxisOf(plane: dittocad.model.document.SketchPlane): Int = when (plane) {
    dittocad.model.document.SketchPlane.XY -> 2
    dittocad.model.document.SketchPlane.XZ -> 1
    dittocad.model.document.SketchPlane.YZ -> 0
}

/**
 * The move handle of a construction plane through three points, [feature], lying as [placed] says: one arrow along the
 * plane's own normal, whichever way it faces, standing at [at], moving all three points along it together; none where
 * a formula gives one of their coordinates.
 */
fun normalHandleOf(feature: Feature, parameters: Map<String, Quantity>, placed: Frame, at: Vec3): List<Handle> {
    val points = ((feature.definition as? FeatureDefinition.Construction)?.datum as? Datum.ThroughPoints)?.points ?: return emptyList()
    val normal = placed.z
    val terms = points.flatMapIndexed { index, point ->
        point.mapIndexed { axis, written -> termOf(Target.Point(index, axis), written, parameters, normal.axis(axis)) }
    }
    val moves = if (terms.any { it == null }) Moves.Not(FORMULA) else Moves.Numbers(terms.filterNotNull())
    return listOf(Handle(HandleName.ALONG_NORMAL, at, normal, at dot normal, moves, free = true, gizmoAxis = ALONG_ITS_NORMAL))
}

/**
 * The origin [definition] is placed by, its coordinates as written, where it has one of its own: an extrusion of a
 * rectangle or a circle, a sketch placed by its own origin, a construction plane or line. A sketched extrusion starts
 * on its sketch, an extrusion of a face on the face, a sketch on a face or a plane on that, and a script, a press or
 * pull, have none.
 */
fun originOf(definition: FeatureDefinition): List<String>? = when (definition) {
    is FeatureDefinition.Extrude -> definition.origin.takeIf {
        definition.profile is ProfileDefinition.Rectangle || definition.profile is ProfileDefinition.Circle
    }
    is FeatureDefinition.Sketch -> definition.sketch.origin.takeIf { definition.sketch.face == null && definition.sketch.on == null }
    // A plane through three points moves by all three: it has no one origin to move.
    is FeatureDefinition.Construction -> definition.datum.origin.takeIf { definition.datum !is Datum.ThroughPoints }
    is FeatureDefinition.Code, is FeatureDefinition.PressPull, is FeatureDefinition.Blend, is FeatureDefinition.Revolve,
    is FeatureDefinition.Pattern, is FeatureDefinition.Mirror, is FeatureDefinition.PlaneCut, is FeatureDefinition.Shell,
    is FeatureDefinition.Draft,
    -> null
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
        is ProfileDefinition.Sketched, is ProfileDefinition.Face, is ProfileDefinition.Frozen -> emptyList()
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

/**
 * Where an extrusion's profile is: the frame it is drawn in, and the middle of what it sweeps; for an extrusion of a
 * face, of the outline it swept, kept when unlinked or [swept] as the last evaluation found the face.
 */
private fun placementOf(
    extrude: FeatureDefinition.Extrude,
    numbers: Numbers,
    sketches: Map<FeatureId, SolvedSketch>,
    swept: ProfileDefinition.Frozen?,
): Pair<Frame, Vec3>? = when (val profile = extrude.profile) {
    is ProfileDefinition.Sketched -> sketches[profile.sketch]?.let { it.frame to lifted(it.frame, middleOf(it)) }
    is ProfileDefinition.Frozen -> placementOf(profile)
    is ProfileDefinition.Face -> swept?.let(::placementOf)
    is ProfileDefinition.Rectangle, is ProfileDefinition.Circle -> drawnAt(extrude, numbers)
}

/** Where an extrusion's rectangle or circle is drawn: on its plane at its origin, and the middle of what it sweeps. */
private fun drawnAt(extrude: FeatureDefinition.Extrude, numbers: Numbers): Pair<Frame, Vec3>? {
    val origin = extrude.origin.map { numbers.length(it) ?: return null }.let { (x, y, z) -> Vec3(x, y, z) }
    val frame = frameOn(extrude.plane, origin)
    val middle = when (val profile = extrude.profile) {
        is ProfileDefinition.Rectangle -> numbers.length(profile.width)?.let { w ->
            numbers.length(profile.height)?.let { h -> origin + frame.x * (w * HALF) + frame.y * (h * HALF) }
        }
        else -> origin
    }
    return middle?.let { frame to it }
}

/**
 * Where [outline] lies: the frame its loops are drawn in, and the middle of the box round them, which a notch or a
 * hole in it does not pull aside.
 */
private fun placementOf(outline: ProfileDefinition.Frozen): Pair<Frame, Vec3>? {
    val (origin, x, normal) = listOf(outline.origin, outline.x, outline.normal).map { Vec3(it[0], it[1], it[2]) }
    val frame = Frame(origin, x, normal cross x)
    val points = outline.regions.flatten().flatMap { loop ->
        when (loop) {
            is FrozenLoop.Round -> listOf(-1.0, 1.0).flatMap { side ->
                listOf(Vec2(loop.centre[0] + side * loop.radius, loop.centre[1]), Vec2(loop.centre[0], loop.centre[1] + side * loop.radius))
            }
            is FrozenLoop.Path -> (listOf(loop.start) + loop.segments.map { it.to }).map { Vec2(it[0], it[1]) }
        }
    }
    if (points.isEmpty()) return null
    val middle = Vec2((points.minOf { it.x } + points.maxOf { it.x }) * HALF, (points.minOf { it.y } + points.maxOf { it.y }) * HALF)
    return frame to lifted(frame, middle)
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
    val middle = mesh?.let { middleOf(face, it) }
    val onFace = face.face.locate(handle.at, Tolerance.DEFAULT) != Containment.OUTSIDE
    when {
        !moves -> null
        // A radius's handle stays on the edge of the circle as seen, where it is on the face: a curved face's middle
        // can be anywhere round it.
        handle.axis != null && onFace -> handle
        middle == null -> handle.takeIf { onFace }
        else -> handle.movedTo(middle, surface.normal(surface.parameters(middle)) * sign(normal dot handle.direction), longestEdgeOf(face))
    }
}

/**
 * The middle of [face] as [mesh] shows it: its centre of area, on its surface, where that is on the face, else the
 * point of the face nearest it. It moves smoothly as the face changes, never hopping from one place to another.
 */
private fun middleOf(face: FaceKey, mesh: FaceMesh): Vec3? {
    val triangles = (mesh.triangles.indices step CORNERS).map { t ->
        Triple(mesh.positions[mesh.triangles[t]], mesh.positions[mesh.triangles[t + 1]], mesh.positions[mesh.triangles[t + 2]])
    }
    val area = triangles.sumOf { (a, b, c) -> ((b - a) cross (c - a)).length }
    if (area == 0.0) return null
    val centre = triangles.fold(Vec3.ZERO) { sum, (a, b, c) -> sum + (a + b + c) * (((b - a) cross (c - a)).length / (CORNERS * area)) }
    val surface = face.face.surface
    val onSurface = surface.point(surface.parameters(centre))
    return if (face.face.locate(onSurface, Tolerance.DEFAULT) != Containment.OUTSIDE) {
        onSurface
    } else {
        triangles.map { closestOn(onSurface, it) }.minByOrNull { it.distanceTo(onSurface) }
    }
}

/** The way [face]'s longest straight edge runs, where it has one. */
private fun longestEdgeOf(face: FaceKey): Vec3? = face.face.edges.filter { it.curve is Line }
    .maxByOrNull { it.startVertex.position.distanceTo(it.endVertex.position) }
    ?.let { (it.endVertex.position - it.startVertex.position).normalized() }

/** The point of triangle [corners] nearest [point]. */
private fun closestOn(point: Vec3, corners: Triple<Vec3, Vec3, Vec3>): Vec3 {
    val (a, b, c) = corners
    val sides = listOf(a to b, b to c, c to a)
    val normal = (b - a) cross (c - a)
    val flat = (normal dot normal).takeIf { it > 0.0 }?.let { point - normal * (((point - a) dot normal) / it) }
    val inside = flat != null && sides.all { (u, v) -> (((v - u) cross (flat - u)) dot normal) >= 0.0 }
    return if (inside) flat else sides.map { (u, v) -> onSegment(point, u, v) }.minBy { it.distanceTo(point) }
}

/** The point of the segment from [from] to [to] nearest [point]. */
private fun onSegment(point: Vec3, from: Vec3, to: Vec3): Vec3 {
    val along = to - from
    val squared = along dot along
    return if (squared == 0.0) from else from + along * (((point - from) dot along) / squared).coerceIn(0.0, 1.0)
}

/**
 * The handles as they were when one was pressed: while it is held each keeps its place on its face, moving only along
 * its own arrow as its face moves, so none jumps about as the face changes under it; let go, they are as the faces are.
 */
class HeldHandles {
    private var atPress: Pair<FeatureId, List<Handle>>? = null

    /** [now], or while [drag] is held, the handles as pressed, each moved along its arrow as far as its face has. */
    fun steady(now: Pair<FeatureId, List<Handle>>?, drag: LiveDrag?): Pair<FeatureId, List<Handle>>? {
        if (drag == null) atPress = now
        val pressed = atPress
        if (drag == null || pressed == null) return now
        val current = now?.second.orEmpty().associateBy { it.name }
        return pressed.first to pressed.second.map { before ->
            val after = current[before.name]
            val moved = after?.let { (it.at - before.at) dot before.direction } ?: if (before.name == drag.handle.name) drag.change else 0.0
            // The move handle's arrows stand on one origin, and move with it as one, whichever is held; while one of
            // them is held, the whole feature moves, and every handle with it.
            val gizmoAt = if (before.gizmoAxis != null || drag.handle.gizmoAxis != null) after?.at else null
            Handle(
                before.name,
                gizmoAt ?: (before.at + before.direction * moved),
                before.direction,
                after?.length ?: before.length,
                before.moves,
                before.axis,
                before.start,
                before.lying,
                before.free,
                before.gizmoAxis,
            )
        }
    }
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
    // Round in the unit lengths are shown in, then back to the model's millimetres.
    val unit = Units.millimetresPerLength
    val zoom = STEPS.indexOfFirst { it * unit >= millimetresPerPixel * SNAP_PIXELS }.let { if (it < 0) STEPS.lastIndex else it }
    val index = when (snap) {
        Snap.ZOOM -> zoom
        Snap.LARGE -> zoom + DECADE
        Snap.NONE -> 0
    }
    return STEPS[index.coerceIn(0, STEPS.lastIndex)] * unit
}

/** [length] rounded to a whole number of [step]s, never shorter than one step. */
fun snapped(length: Double, step: Double): Double = stepped(length, step).coerceAtLeast(step)

/** [change] rounded to a whole number of [step]s, either way. */
fun stepped(change: Double, step: Double): Double = kotlin.math.round(change / step) * step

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

    /** The move handle's arrows, by the coordinate of the origin each sets, named as the inspector names them. */
    val ORIGIN = listOf("Origin x", "Origin y", "Origin z")

    /** The move handle's one arrow of a plane through three points, along the plane's own normal. */
    const val ALONG_NORMAL = "Along its normal"

    /** The move handle's origin point, which moves the origin in all three axes at once. */
    const val ORIGIN_POINT = "Origin"

    /** The move handle's squares, by the axis each is square to: each moves the origin in the plane of the other two. */
    val MOVE_IN = listOf("Move in YZ", "Move in XZ", "Move in XY")
}

private const val FORMULA = "A formula sets it: edit the formula to change it"
private const val NO_SKETCH = "Its sketch is not there"

/** What [Handle.gizmoAxis] is for an arrow along a plane's own normal, which is none of the model's axes. */
const val ALONG_ITS_NORMAL = 3
private const val NO_DISTANCE = "It runs without end or up to a plane or a face: its distance does not apply"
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
