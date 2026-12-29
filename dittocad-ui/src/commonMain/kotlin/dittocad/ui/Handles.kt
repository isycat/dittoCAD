// It places handles on the part's own faces, which are drawn where their solids stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Element
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.radiusOf
import dittocad.model.evaluation.OwnMotion
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.frameOn
import dittocad.model.evaluation.lengthWritten
import dittocad.model.evaluation.lifted
import dittocad.model.evaluation.placement
import dittocad.model.evaluation.planeOf
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.drawnAlong
import dittocad.viewport.drawnAt
import dittocad.viewport.standingAlong
import dittocad.viewport.standingAt
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin

/**
 * A handle on the model that moves one face of a feature: drawn at [at], on the face, and dragged along [direction],
 * the way the face moves out. [name] says what it moves; [length] is the size it shows, which grows as it is dragged
 * out: from nothing up, or, of a size that shrinks as its face moves out, an outside fillet's, from below nothing up to
 * it. [moves] says what dragging it changes. A radius's handle has the [axis] it grows from, a point on it and its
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
    /** The lengths it can be dragged to, where what it moves stops somewhere; null where it goes on either way. */
    val reach: ClosedFloatingPointRange<Double>? = null,
    /** What it shows for a length it is dragged to, where that is no length: a turn's angle, a pattern's count. */
    val says: ((Double) -> String)? = null,
    /** Whether it is a ring of the move tool, dragged round its [direction] to set an angle in degrees. */
    val ring: Boolean = false,
    /** The locked parameter it would set, where it sets one: shown and held, it changes nothing until that is unlocked. */
    val locked: String? = null,
    /** Which of several picks it stands on, where each shows handles of its own that may share a [name]; null for one. */
    val of: String? = null,
    /** How it stands for each view, where the view places it: [at] and [direction] are then its place for none in particular. */
    val turning: Turning? = null,
    /** The constraint its drag keeps, where one holds what it moves: shown beside its head as that constraint's icon. */
    val held: String? = null,
    /** The length a size typed for it stands for, where it shows a size its face moves some share of: a blend's; else null. */
    val sized: ((Double) -> Double)? = null,
) {
    /** What a press takes it by, and lights it by: its [name], told apart from another pick's handle of that name. */
    val key: String get() = of?.let { "$name $it" } ?: name

    /** Whether it is a part of the scale tool's handle, ending in a ball. */
    val scales: Boolean get() = name == HandleName.SCALE

    /** Whether it is an arrow of the move handle. */
    val movesOrigin: Boolean get() = gizmoAxis != null && !ring && !scales

    /** The same handle, setting [moves] as far as [reach] lets it, [locked] by that parameter, on pick [of], keeping [held]. */
    fun copying(
        moves: Moves = this.moves,
        of: String? = this.of,
        reach: ClosedFloatingPointRange<Double>? = this.reach,
        locked: String? = this.locked,
        held: String? = this.held,
    ): Handle =
        Handle(name, at, direction, length, moves, axis, start, lying, free, gizmoAxis, reach, says, ring, locked, of, turning, held, sized)

    /** This handle where [sight] places it: itself where no view does. */
    fun seenBy(sight: HandleSight): Handle {
        val (point, towards) = turning?.placed(sight) ?: return this
        return Handle(
            name, point, towards, length, moves, axis, start, lying, free, gizmoAxis, reach, says, ring, locked, of, turning, held,
            sized,
        )
    }

    /** The parameter it sets, where it sets one: what its size is shown as, "thickness = 20". */
    val parameter: String? get() = (moves as? Moves.Numbers)?.terms?.firstNotNullOfOrNull { (it.number as? Target.Parameter)?.name }

    /**
     * The kind of number it sets, which a value typed for it is written and read in: an angle for a ring, a plain number
     * where it says something other than a length (a count, a scale), a length otherwise.
     */
    val dimension: Dimension get() = when {
        ring -> Dimension.ANGLE
        sized != null -> Dimension.LENGTH
        says != null -> Dimension.NONE
        else -> Dimension.LENGTH
    }

    /** [length] as this handle shows it: by [says], or as a length. */
    fun written(length: Double): String = says?.invoke(length) ?: startingSize(length)

    /** What [expression] sets this handle to, read as its [dimension]: a ring's in degrees; null where it is not one. */
    fun numberOf(expression: String, parameters: Map<String, Quantity>): Double? =
        quantityOf(expression, parameters, dimension)?.value?.let { if (ring) it / RADIANS_PER_DEGREE else sized?.invoke(it) ?: it }

    /** [length] as far as this handle goes: within its [reach]. */
    fun within(length: Double): Double = reach?.let(length::coerceIn) ?: length

    /** Whether it drags; one that does not says why in [why]. */
    val drags: Boolean get() = moves is Moves.Numbers

    val why: String? get() = (moves as? Moves.Not)?.why

    /**
     * What dragging it to [length] changes: each number moved by its share of the change from [Handle.length], written
     * by [write], to the micrometre unless it says otherwise; null where it does not drag.
     */
    fun drag(length: Double, write: (Double) -> String = ::startingSize): List<Change>? =
        (moves as? Moves.Numbers)?.takeIf { locked == null }?.terms?.map { term ->
            val value = term.value + term.perMillimetre * (within(length) - this.length)
            // A sketch's point or free radius is kept as solved, not written as a size: rounding it would move what it holds.
            Change(term.number, term.writing?.invoke(value) ?: if (term.number.isPlace) lengthWritten(value) else write(value))
        }

    /** The size that brings this handle's face to [point]: along its direction, or for a radius, out from its axis. */
    fun lengthReaching(point: Vec3): Double = axis?.let { (on, along) ->
        val offset = point - on
        (offset - along * (offset dot along)).length
    } ?: (length + ((point - at) dot direction))

    /** This handle where [motion] carries it: its place and its axis moved, its ways turned. */
    fun carried(motion: Transform): Handle = Handle(
        name, motion.point(at), motion.direction(direction), length, moves,
        axis?.let { (on, along) -> motion.point(on) to motion.direction(along) }, start, lying?.let(motion::direction), free, gizmoAxis,
        reach, says, ring, of = of, turning = turning?.carried(motion), sized = sized,
    )

    /**
     * This handle where a feature's own [motion] carries it, its growth among it: standing and pointing where the motion
     * takes it, as long as it is there, each number it sets moving that many times less for each millimetre it is
     * dragged, and showing the number itself, as the run grows what the number makes.
     */
    fun carried(motion: OwnMotion): Handle {
        val growth = motion.growth
        val moved = carried(motion.carry)
        if (growth == 1.0) return moved
        val terms = (moves as? Moves.Numbers)?.terms?.map { it.copy(perMillimetre = it.perMillimetre / growth) }
        return Handle(
            name, moved.at, moved.direction.normalized(), length * growth, terms?.let(Moves::Numbers) ?: moves,
            moved.axis?.let { (on, along) -> on to along.normalized() }, start, moved.lying?.normalized(), free, gizmoAxis,
            reach?.let { it.start * growth..it.endInclusive * growth }, { shown -> sizeText(this, shown / growth) }, ring, locked, of,
            turning?.carried(motion.carry, unit = true),
            held,
            sized?.let { of -> { typed -> of(typed) * growth } },
        )
    }

    /** The same handle standing at [point], pointing [towards]. */
    fun movedTo(point: Vec3, towards: Vec3 = direction, lying: Vec3? = this.lying) = Handle(
        name, point, towards, length, moves, axis, start, lying, free, gizmoAxis, reach, says, ring,
        of = of, held = held, sized = sized,
    )
}

/**
 * A handle held: [handle] as it was pressed, the size it sets now, and how that snaps; with the move handle's square,
 * the other arrow it moves [across] with it.
 */
data class LiveDrag(val handle: Handle, val length: Double, val snap: Snap, val across: LiveDrag? = null) {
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

/**
 * One [number] a drag changes: its [value] now, and how much it changes for each millimetre the handle moves out. Where
 * [number] is a parameter, [own] is the number of the element that names it, which a drag sets instead where the
 * parameter is not that element's own (report 281).
 */
data class Term(
    val number: Target,
    val value: Double,
    val perMillimetre: Double,
    val own: Target? = null,
    /** How it is written where it is no length: an angle in degrees, a count whole; null for a length. */
    val writing: ((Double) -> String)? = null,
)

/** A number of a feature's definition, or the parameter that gives it. */
sealed interface Target {
    data class Size(val field: SizeField) : Target

    /** Coordinate [axis], 0 to 2, of an extrusion's origin. */
    data class Origin(val axis: Int) : Target

    /** How far wall [index] of a prism no longer regular stands out from a regular one's. */
    data class Wall(val index: Int) : Target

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

    /**
     * Where [movers] stand along [direction], in the view's coordinates: the first's handle, its origin carried where it
     * stands, that far along it, the others carried as far.
     */
    data class Along(val movers: List<Mover>, val direction: Vec3) : Target

    /** How far [movers] are turned about [about] since the drag began, in degrees: their rotation, turned so. */
    data class Spin(val movers: List<Mover>, val about: dittocad.kernel.geometry.Line) : Target

    /** Coordinate [axis], 0 to 2, of [mover]'s location, written as typed. */
    data class Location(val mover: Mover, val axis: Int) : Target

    /** Angle [axis], 0 to 2, A, B or C, of [mover]'s rotation, written as typed. */
    data class Rotation(val mover: Mover, val axis: Int) : Target

    /** How many times a volume is grown about its own origin. */
    data object Grow : Target

    /**
     * How far flat [face] of [body] is rotated about [about], [axis] picked for it, or else its own axis [which] through
     * its middle, since the drag began. It lay through [at], facing [normal], as the drag began.
     */
    data class FaceSpin(
        val face: dittocad.model.document.FaceReference,
        val about: dittocad.kernel.geometry.Line,
        val at: dittocad.kernel.math.Vec3,
        val normal: dittocad.kernel.math.Vec3,
        val body: String,
        val which: Int = 0,
        val axis: dittocad.model.document.RotationAxis? = null,
    ) : Target

    /**
     * How far [face] is pressed or pulled, on [body] alone where its name is on several: the press-pull of it, added
     * by the first step of a drag and changed by every step after.
     */
    data class FaceMove(val face: FaceName, val body: BodyId? = null) : Target

    /** The size of the half of a blend that a cut divided, the half wall [at] of the cut bounds, unlinked from the blend's. */
    data class Half(val at: dittocad.model.document.FaceReference, val field: SizeField = SizeField.DISTANCE) : Target

    /** The size of [run], the run of a fillet a file made, end to end: a Fillet element of its own once it is set. */
    data class Run(val run: dittocad.model.evaluation.FilletRun) : Target
}

/**
 * Whether [this] number is where a sketch's point is or how big its free circle is, kept as a number, not written; or
 * where a handle moving things along a way stands, which only says how far to carry them: rounded, it carries them
 * by the rounding as well.
 */
private val Target.isPlace: Boolean get() =
    this is Target.Along || (this is Target.Of && (inner is Target.SketchPoint || inner is Target.SketchRadius))

/** One number set by a drag, to [expression]. */
data class Change(val number: Target, val expression: String)

/**
 * The handles of [feature]'s faces, where it is an extrusion whose numbers all evaluate: the end it sweeps to, which
 * its distance moves, and the start, which its origin and distance move together; a rectangle's sides, its far sides by
 * its width and height, its near ones by its origin with them; a circle's side by its radius, where its radius size
 * ends on the end the viewer sees, on the edge of the circle as seen, pointing out towards the screen's right. A sketched extrusion's end moves
 * by its distance; its start moves its sketch, [drawn] gives it, along its normal, its distance with it; each of its
 * walls moves what places it in the sketch ([wallHandles]). An extrusion of a face, linked or unlinked, stands on the
 * outline it swept, [swept] for a linked one as the last evaluation found it; its end moves by its distance, its start
 * is the face's.
 *
 * No view is asked: a handle placed by it, a circle's radius, says how it turns ([Handle.turning]), so all are found
 * once for what they are of, however the view turns.
 */
internal fun handlesOf(
    feature: Feature,
    parameters: Map<String, Quantity>,
    sketches: Map<FeatureId, SolvedSketch>,
    swept: ProfileDefinition.Frozen? = null,
    scope: Transform = Transform.IDENTITY,
    locked: Set<String> = emptySet(),
    drawn: (FeatureId) -> SketchDefinition? = { null },
): List<Handle> {
    val extrude = feature.definition as? ExtrudeFeature ?: return emptyList()
    val numbers = Numbers(extrude, parameters, scope)
    val distance = numbers.length(extrude.distance) ?: return emptyList()
    val (frame, middle) = placementOf(extrude, numbers, sketches, swept) ?: return emptyList()
    val sweep = frame.z * distance
    val out = frame.z * wayOf(distance)
    // Its distance moves its end only where it runs its distance: without end, or up to a plane or a face, it does not.
    val runsItsDistance = extrude.extent == Extent.Distance
    val end = if (runsItsDistance) {
        numbers.handle(HandleName.DISTANCE, middle + sweep, out, abs(distance), listOf(numbers.size(SizeField.DISTANCE, wayOf(distance))))
    } else {
        Handle(HandleName.DISTANCE, middle + sweep, out, abs(distance), Moves.Not(NO_DISTANCE))
    }
    val sketched = (extrude.profile as? ProfileDefinition.Sketched)?.let { profile ->
        drawn(profile.sketch)?.let { SketchedProfile(profile.sketch, it, parameters, locked) }?.let { it to profile }
    }
    val start = startOf(numbers, sketched?.first, frame, middle, distance)
    // A radius drags from any side: from the edge the screen's right points to, across the view, never at the eye.
    val seen = { right: Vec3, _: Vec3 ->
        (right - frame.z * (right dot frame.z)).takeIf { it.length > SIDE_ON }?.normalized() ?: frame.x
    }
    val walls = sketched?.let { (sketch, profile) ->
        sketches[profile.sketch]?.let { wallHandles(sketch, it, profile.regions, sweep * HALF, seen) }
    }.orEmpty()
    // A circle's radius drags from where its size ends, on the end its size is drawn on (report 582).
    val capSeen = { facing: Vec3 -> if ((out dot facing) > 0) sweep else Vec3.ZERO }
    return Profile(frame, sweep * HALF, capSeen, seen, numbers).handles(extrude.profile) + walls + end + start
}

/**
 * The handle on the start of the extrusion [numbers] are of, drawn at [middle], [distance] from its end: it moves with its distance, so its
 * end stays, by moving its own origin or its sketch, [sketched], in [frame]; one that starts on a face does not drag.
 */
private fun startOf(numbers: Numbers, sketched: SketchedProfile?, frame: Frame, middle: Vec3, distance: Double): Handle {
    val extrude = numbers.extrude
    val runsItsDistance = extrude.extent == Extent.Distance
    val out = frame.z * wayOf(distance)
    val startsOn = when (extrude.profile) {
        is ProfileDefinition.Sketched -> if (sketched == null) NO_SKETCH else null
        is ProfileDefinition.Face -> Language.spoken.itStartsOnTheFaceIt()
        is ProfileDefinition.Frozen -> Language.spoken.itStartsWhereItsFaceWas()
        is ProfileDefinition.Drawn -> if (runsItsDistance) null else NO_DISTANCE
    }
    if (startsOn != null) return Handle(HandleName.START, middle, -out, abs(distance), Moves.Not(startsOn), start = true)
    val moves = sketched?.let { sketchMoving(it, frame, -out) } ?: numbers.origin(-out)
    val distanceTerms = if (runsItsDistance) listOf(numbers.size(SizeField.DISTANCE, wayOf(distance))) else emptyList()
    return numbers.handle(HandleName.START, middle, -out, abs(distance), distanceTerms + moves, true)
}

/**
 * The terms that move [sketch], lying in [frame], along [out], square to its plane: the coordinate of its origin that
 * runs that way, in the model on a principal plane, else along the normal of the plane it is placed in.
 */
private fun sketchMoving(sketch: SketchedProfile, frame: Frame, out: Vec3): List<Term?> {
    val origin = sketch.definition.origin
    val principal = planeOf(sketch.definition, sketch.parameters) != null
    val axes = if (principal) (0 until AXIS_COUNT).filter { abs(out.axis(it)) > SIDE_ON } else listOf(AXIS_COUNT - 1)
    return axes.map { axis ->
        val along = if (principal) out.axis(axis) else out dot frame.z
        termOf(Target.Of(sketch.feature, Target.Origin(axis)), origin[axis], sketch.parameters, along)
    }
}

/**
 * Which way along its plane's normal an extrusion [distance] long runs: against it where negative, else along it, 0
 * included, so its arrow at 0 points out and drags it out, as its tool starts there (owner, 2026-11-20).
 */
private fun wayOf(distance: Double): Double = if (distance < 0.0) -1.0 else 1.0

/** An extrusion's numbers with [parameters]: what each comes to, and what dragging it changes, placed where its [scope] stands. */
private class Numbers(val extrude: ExtrudeFeature, val parameters: Map<String, Quantity>, val scope: Transform) {
    fun length(expression: String): Double? = lengthOf(expression, parameters)

    /** [field]'s number, growing by [perMillimetre] as the handle moves out. */
    fun size(field: SizeField, perMillimetre: Double): Term? = expressionOf(field)?.let { term(Target.Size(field), it, perMillimetre) }

    /** How far wall [index] of a prism stands out, [expression], growing as its handle moves out. */
    fun wall(index: Int, expression: String): Term? = term(Target.Wall(index), expression, 1.0)

    /** The origin's coordinates, in its scope's own, that move with a side moving out along [out]. */
    fun origin(out: Vec3): List<Term?> {
        val own = scope.inverse().direction(out)
        return (0 until AXIS_COUNT).filter { abs(own.axis(it)) > SIDE_ON }.map { axis ->
            term(Target.Origin(axis), extrude.origin[axis], own.axis(axis))
        }
    }

    fun handle(
        name: String,
        at: Vec3,
        out: Vec3,
        size: Double,
        terms: List<Term?>,
        start: Boolean = false,
        axis: Pair<Vec3, Vec3>? = null,
        turning: Turning? = null,
    ): Handle {
        val formula = terms.indexOfFirst { it == null }
        val moves = if (formula < 0) Moves.Numbers(terms.filterNotNull()) else Moves.Not(FORMULA)
        return Handle(name, at, out, size, moves, axis, start, turning = turning)
    }

    private fun term(number: Target, expression: String, perMillimetre: Double): Term? =
        termOf(number, expression, parameters, perMillimetre)

    private fun expressionOf(field: SizeField): String? = when (field) {
        SizeField.DISTANCE -> extrude.distance
        SizeField.WIDTH -> (extrude.profile as ProfileDefinition.Rectangle).width
        SizeField.HEIGHT -> (extrude.profile as ProfileDefinition.Rectangle).height
        SizeField.RADIUS -> radiusOf(extrude.profile)
        SizeField.SECOND_DISTANCE, SizeField.ANGLE, SizeField.SIDES, SizeField.SPACING, SizeField.COUNT, SizeField.THICKNESS,
        SizeField.PORTION, SizeField.DIAMETER,
        -> null
    }
}

/**
 * A term for [number], written as [expression], with [parameters]: the parameter it names, the number itself, or null
 * for a formula, which a drag cannot set.
 */
internal fun termOf(number: Target, expression: String, parameters: Map<String, Quantity>, perMillimetre: Double): Term? {
    val typed = expression.trim()
    val value = lengthOf(typed, parameters) ?: return null
    return when {
        typed in parameters -> Term(Target.Parameter(typed), value, perMillimetre, own = number)
        evaluateExpression(typed, emptyMap()).valueOrNull() != null -> Term(number, value, perMillimetre)
        else -> null
    }
}

internal fun lengthOf(expression: String, parameters: Map<String, Quantity>): Double? =
    evaluateExpression(expression, parameters).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }?.value

/**
 * A profile drawn in [frame], the handles of its sides placed [halfway] along the sweep, a circle's on its [seen] side
 * at the end [capSeen] along the sweep, where its radius is drawn.
 */
private class Profile(
    val frame: Frame,
    val halfway: Vec3,
    val capSeen: (facing: Vec3) -> Vec3,
    val seen: (right: Vec3, up: Vec3) -> Vec3,
    val numbers: Numbers,
) {
    fun handles(profile: ProfileDefinition): List<Handle> = when (profile) {
        is ProfileDefinition.Rectangle -> rectangle(numbers.length(profile.width), numbers.length(profile.height))
        is ProfileDefinition.Circle -> radiusOf(profile)?.let(numbers::length)?.let { radius ->
            val terms = listOf(numbers.size(SizeField.RADIUS, 1.0))
            val turning = Turning(frame.origin, radius, seen, capSeen)
            val (at, out) = turning.placed(HandleSight.NONE)
            listOf(numbers.handle(HandleName.RADIUS, at, out, radius, terms, axis = frame.origin to frame.z, turning = turning))
        }.orEmpty()
        // A polygon's walls carry its handles: a radius handle off a corner would stand on no face and do what they do.
        is ProfileDefinition.Polygon -> radiusOf(profile)?.let(numbers::length)?.let { sides(profile, it) }.orEmpty()
        is ProfileDefinition.Sketched, is ProfileDefinition.Face, is ProfileDefinition.Frozen -> emptyList()
    }

    /**
     * A prism's walls, each dragged out or in square to itself: every wall moves alike, its radius growing as the wall
     * goes out, so it stays regular (SK-07); one wall never moves alone.
     */
    private fun sides(polygon: ProfileDefinition.Polygon, radius: Double): List<Handle> {
        val corners = cornersOf(polygon, numbers.parameters) ?: return emptyList()
        val apothem = radius * cos(PI / corners.sides)
        // A regular prism's walls all move with its radius; once its Regular constraint is removed, each moves alone.
        val walls = polygon.walls.map { numbers.length(it) ?: return emptyList() }.takeIf { it.size == corners.sides }
        val regular = listOf(numbers.size(SizeField.RADIUS, 1 / cos(PI / corners.sides)))
        return (0 until corners.sides).map { side ->
            val turn = corners.angle + PI * (2 * side + 1) / corners.sides
            val out = frame.x * cos(turn) + frame.y * sin(turn)
            val apart = apothem + (walls?.get(side) ?: 0.0)
            val terms = if (walls == null) regular else listOf(numbers.wall(side, polygon.walls[side]))
            val handle = numbers.handle("${HandleName.SIDE} ${side + 1}", frame.origin + out * apart + halfway, out, apart, terms)
            if (polygon.regular) handle.copying(held = Language.spoken.regular()) else handle
        }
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
    extrude: ExtrudeFeature,
    numbers: Numbers,
    sketches: Map<FeatureId, SolvedSketch>,
    swept: ProfileDefinition.Frozen?,
): Pair<Frame, Vec3>? = when (val profile = extrude.profile) {
    is ProfileDefinition.Sketched -> sketches[profile.sketch]?.let { it.frame to lifted(it.frame, it.geometry.middle) }
    is ProfileDefinition.Frozen -> profile.placement()
    is ProfileDefinition.Face -> swept?.placement()
    is ProfileDefinition.Drawn -> drawnAt(extrude, numbers)
}

/**
 * Where an extrusion's rectangle or circle is drawn: on its plane at its origin, and the middle of what it sweeps, carried
 * where its scope stands, turned with it, as the engine builds it at its own origin and places it there.
 */
private fun drawnAt(extrude: ExtrudeFeature, numbers: Numbers): Pair<Frame, Vec3>? {
    val origin = extrude.origin.map { numbers.length(it) ?: return null }.let { (x, y, z) -> Vec3(x, y, z) }
    val frame = frameOn(extrude.plane, origin)
    val middle = when (val profile = extrude.profile) {
        is ProfileDefinition.Rectangle -> numbers.length(profile.width)?.let { w ->
            numbers.length(profile.height)?.let { h -> origin + frame.x * (w * HALF) + frame.y * (h * HALF) }
        }
        else -> origin
    }
    return middle?.let { frame.transformed(numbers.scope) to numbers.scope.point(it) }
}

/**
 * The handles among [handles] that move [face]: those that move the plane or the surface [face] lies on, along its
 * normal, as a push or a pull. Each stands on the middle of the face as [mesh] shows it, square to the face there,
 * pointing the way the face moves out; without a mesh, where it is.
 */
fun handlesMoving(face: FaceKey, handles: List<Handle>, mesh: FaceMesh?): List<Handle> = handles.mapNotNull { handle ->
    // Worked out where the face's solid stands, the handle carried there from where it is drawn, and drawn back.
    val surface = face.face.surface
    val (at, along) = face.standingAt(handle.at) to face.standingAlong(handle.direction)
    val normal = surface.normal(surface.parameters(at))
    val moves = abs(surface.signedDistance(at)) <= ON_FACE && abs(normal dot along) >= ALONG_NORMAL
    // Only a handle that moves the face is looked for on it: a prism's every wall has a handle, and each look scans the face.
    if (!moves) return@mapNotNull null
    val middle = mesh?.let { middleOf(face.face, it) }
    val onFace = Located.on(face.face, at) != Containment.OUTSIDE
    when {
        // A radius's handle stays on the edge of the circle as seen, where it is on the face: a curved face's middle
        // can be anywhere round it.
        handle.axis != null && onFace -> handle
        middle == null -> handle.takeIf { onFace }
        else -> handle.movedTo(
            face.drawnAt(middle),
            face.drawnAlong(surface.normal(surface.parameters(middle))) * sign(normal dot along),
            longestEdgeOf(face),
        )
    }
}

/**
 * The handle that presses or pulls [face] alone along its outward normal, standing on its middle as [mesh] shows it:
 * the distance of [moving], the press-pull that moves it, with [parameters]; else a new press-pull of it, on [body]
 * alone where that is named. It goes only as far as [reach], the distances the face can be moved to. The face move
 * moves [moves]: the face itself, or the original a copy's face copies.
 */
fun faceMoveHandleOf(
    face: FaceKey,
    mesh: FaceMesh?,
    moving: Feature?,
    parameters: Map<String, Quantity>,
    reach: ClosedFloatingPointRange<Double>,
    body: BodyId? = null,
    moves: FaceName = face.name,
): Handle? {
    val middle = mesh?.let { middleOf(face.face, it) } ?: return null
    val written = (moving?.definition as? FaceMoveFeature)?.distance ?: NOTHING
    val target = moving?.let { Target.Of(it.id, Target.Size(SizeField.DISTANCE)) } ?: Target.FaceMove(moves, body)
    val value = lengthOf(written, parameters) ?: return null
    val moves = termOf(target, written, parameters, 1.0)?.let { Moves.Numbers(listOf(it)) } ?: Moves.Not(FORMULA)
    // A new press-pull's handle is no size of the face's maker, so a click on it opens none of the maker's sizes.
    val name = if (moving == null) HandleName.FACE_MOVE else HandleName.DISTANCE
    // Written to the micrometre, a drag stops at the micrometre each end of what the faces round it allow is.
    val inside = reachEnd(reach.start, inward = 1.0)..reachEnd(reach.endInclusive, inward = -1.0)
    val (at, out) = face.drawnAt(middle) to face.drawnAlong(face.face.normalAt(middle))
    return Handle(name, at, out, value, moves, lying = longestEdgeOf(face), free = true, reach = inside)
}

/**
 * The middle of [face] as [mesh] shows it: its centre of area, on its surface, where that is on the face, else the
 * point of the face nearest it. It moves smoothly as the face changes, never hopping from one place to another.
 */
internal fun middleOf(face: Face, mesh: FaceMesh): Vec3? = Located.middleOf(face, mesh) { middleWorkedOut(face, mesh) }

private fun middleWorkedOut(face: Face, mesh: FaceMesh): Vec3? {
    val triangles = (mesh.triangles.indices step CORNERS).map { t ->
        Triple(mesh.positions[mesh.triangles[t]], mesh.positions[mesh.triangles[t + 1]], mesh.positions[mesh.triangles[t + 2]])
    }
    val area = triangles.sumOf { (a, b, c) -> ((b - a) cross (c - a)).length }
    if (area == 0.0) return null
    val centre = triangles.fold(Vec3.ZERO) { sum, (a, b, c) -> sum + (a + b + c) * (((b - a) cross (c - a)).length / (CORNERS * area)) }
    val surface = face.surface
    val off = offAxis(surface, centre, triangles, kotlin.math.sqrt(area))
    val onSurface = surface.point(surface.parameters(off))
    return if (Located.on(face, onSurface) != Containment.OUTSIDE) {
        onSurface
    } else {
        triangles.map { closestOn(onSurface, it) }.minByOrNull { it.distanceTo(onSurface) }
    }
}

/**
 * [centre], a round face's centre of area, moved out from its axis as far as the face's [triangles] stand from it. As it
 * is it lies nearer the axis than the face, and the point of a rim's fillet or chamfer nearest it is at that face's edge,
 * not its middle, where it goes another distance than its size says. One on the axis, as a whole way round's is, goes
 * toward the surface's own x, which stays as the face grows or shrinks: which way round its nearest point is would be
 * the rounding of the mesh's sum, a new way each time the face changed, the handle and the radius drawn from it swinging
 * round as it is dragged. [scale] is the face's size.
 */
private fun offAxis(surface: Surface, centre: Vec3, triangles: List<Triple<Vec3, Vec3, Vec3>>, scale: Double): Vec3 {
    val axis = when (surface) {
        is Cylinder -> surface.frame
        is Cone -> surface.frame
        is Torus -> surface.frame
        else -> return centre
    }
    fun radial(point: Vec3) = (point - axis.origin).let { it - axis.z * (it dot axis.z) }
    val shares = triangles.map { (a, b, c) -> ((b - a) cross (c - a)).length }
    val far = triangles.zip(shares).sumOf { (corners, share) ->
        radial((corners.first + corners.second + corners.third) / CORNERS.toDouble()).length * share
    } / shares.sum()
    val away = radial(centre)
    return centre - away + (if (away.length > scale * ON_AXIS) away.normalized() else axis.x) * far
}

// A centre of area this near its face's axis, as a share of the face's size, lies on it.
private const val ON_AXIS = 1e-3

/** The way [face]'s longest straight edge runs, where it has one. */
private fun longestEdgeOf(face: FaceKey): Vec3? = face.face.edges.filter { it.curve is Line }
    .maxByOrNull { it.startVertex.position.distanceTo(it.endVertex.position) }
    ?.let { face.drawnAlong((it.endVertex.position - it.startVertex.position).normalized()) }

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
    private var atPress: Pair<FeatureId?, List<Handle>>? = null

    /** [now], or while [drag] is held, the handles as pressed, each moved along its arrow as far as its face has. */
    fun steady(now: Pair<FeatureId?, List<Handle>>?, drag: LiveDrag?): Pair<FeatureId?, List<Handle>>? {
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
                before.reach,
                before.says,
                before.ring,
                of = before.of,
            )
        }
    }
}

/**
 * How a drag snaps, as keys held say: to round steps for the zoom; to large steps, ten times those; or not at all, to
 * the finest step, a hundredth.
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

internal fun Vec3.axis(axis: Int): Double = when (axis) {
    0 -> x
    1 -> y
    else -> z
}

/** What each handle is called, by what it moves. */
object HandleName {
    const val DISTANCE = HandleNames.DISTANCE

    const val FACING = HandleNames.FACING

    /** The handle that extends or cuts a face no face move moves yet. */
    val FACE_MOVE: String get() = Language.spoken.extendOrCut()

    // A revolve's or a pattern's angle, a pattern's spacing and count, a shell's walls: named as the inspector names them.
    val ANGLE: String get() = Language.spoken.angle()
    val SPACING: String get() = Language.spoken.spacing()
    val COUNT: String get() = Language.spoken.count()
    val THICKNESS: String get() = Language.spoken.thickness()

    /** A sweep's end, which sets how far along its path it is carried (regression case 275). */
    val PORTION: String get() = Language.spoken.portion()
    val START: String get() = Language.spoken.start()
    const val WIDTH = HandleNames.WIDTH
    const val HEIGHT = HandleNames.HEIGHT
    const val WIDTH_START = HandleNames.WIDTH_START
    const val HEIGHT_START = HandleNames.HEIGHT_START
    const val RADIUS = HandleNames.RADIUS

    /** A prism's wall, by its number round from its first corner: it sets the radius, as every wall moves alike. */
    val SIDE: String get() = Language.spoken.side()

    /** The move handle's arrows, by the coordinate of the origin each sets, named as the inspector names them. */
    val ORIGIN get() = listOf(Language.spoken.originX(), Language.spoken.originY(), Language.spoken.originZ())

    /** The arrows that move a thing, by its own axis each runs along: each sets its location along it. */
    val LOCATION = HandleNames.LOCATION

    /** The move handle's one arrow of a plane through three points, along the plane's own normal. */
    val ALONG_NORMAL: String get() = Language.spoken.alongItsNormal()

    /** The move handle's point, which moves a thing along all three axes at once. */
    val ORIGIN_POINT: String get() = Language.spoken.location()

    /** The move tool's rings, by the thing's own axis each turns it about. */
    val TURN get() = listOf(Language.spoken.rotateAboutX(), Language.spoken.rotateAboutY(), Language.spoken.rotateAboutZ())

    /** The move tool's one ring about the edge, round face's axis or construction line picked. */
    val TURN_ABOUT_LINE: String get() = Language.spoken.rotateAboutTheLinePicked()
    val SCALE: String get() = Language.spoken.scaleAboutItsOrigin()

    /** The move handle's squares, by the axis each is square to: each moves the origin in the plane of the other two. */
    val MOVE_IN get() = listOf(Language.spoken.moveInYz(), Language.spoken.moveInXz(), Language.spoken.moveInXy())
}

// A press-pull starts from where its face is; its distance is written to the micrometre.
private const val NOTHING = "0 mm"

internal val FORMULA: String get() = Language.spoken.aFormulaSetsItEditThe()
private val NO_SKETCH: String get() = Language.spoken.itsSketchIsNotThere()

/**
 * What [Handle.gizmoAxis] is for an arrow along a plane's own normal, a ring about a line or the scale handle's middle:
 * none of the model's axes.
 */
const val ALONG_ITS_NORMAL = 3
private val NO_DISTANCE: String get() = Language.spoken.itRunsWithoutEndOrUp()
private const val HALF = 0.5
internal const val AXIS_COUNT = 3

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
