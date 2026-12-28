// It finds handles on the part's own solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Axis
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SweepFeature
import dittocad.model.evaluation.baseOf
import dittocad.model.evaluation.makerOf
import dittocad.viewport.InPart
import dittocad.viewport.MeshPlacing
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.Work
import dittocad.viewport.drawnAlong
import dittocad.viewport.drawnAt
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/**
 * The handles on what [feature] made, where its number is no extrusion's (regression case 275), one way for every kind:
 * an arrow on a face it made, out along the way that face goes as the number grows, its length the distance that face
 * has gone, each millimetre along it the number's share. A revolve's angle on its end, as far round as a whole turn; a
 * pattern's spacing on its first copy and its count on the far side of its last, along its axis or round it, and round
 * an axis short of a whole turn its angle on its last copy; a shell's thickness on each wall it made; a blend's radius
 * or distance on each face it made, so dragging a fillet or a chamfer sizes it (report 310). [turn] is the
 * axis a revolve turned about, as the evaluation says; [scene] what is drawn. A sweep's portion on its end, as far as
 * the whole of its path, [path] long. A blend's on each face of a file's solid it holds as the file made it, [held],
 * each with the two faces it blends. None where a number does not evaluate.
 */
internal fun madeHandlesOf(
    feature: Feature,
    parameters: Map<String, Quantity>,
    scene: Scene,
    turn: Pair<Vec3, Vec3>?,
    path: Double? = null,
    held: Map<FaceName, Pair<FaceName, FaceName>> = emptyMap(),
): List<Handle> {
    // Asked on every frame of a turn while the feature is selected, though none of it is the view's: found once for the
    // feature, its values and the scene as they are.
    val key = MadeKey(feature, parameters, scene, turn, path, held)
    madeLast?.takeIf { it.first == key }?.let { return it.second }
    return handlesMadeBy(key).also { madeLast = key to it }
}

/** What a feature's handles on what it made were found for; the values and the scene as the very ones they were. */
private class MadeKey(
    val feature: Feature,
    val parameters: Map<String, Quantity>,
    val scene: Scene,
    val turn: Pair<Vec3, Vec3>?,
    val path: Double?,
    val held: Map<FaceName, Pair<FaceName, FaceName>>,
) {
    override fun equals(other: Any?) = other is MadeKey && other.feature == feature && other.parameters === parameters &&
        other.scene === scene && other.turn == turn && other.path == path && other.held == held

    override fun hashCode() = feature.hashCode()
}

// The handles found last, with what they were found for.
private var madeLast: Pair<MadeKey, List<Handle>>? = null

/** How many times a feature's handles on what it made were found, since the start: once a scene, however the view turns. */
internal val madeHandlesFound = Work()

private fun handlesMadeBy(key: MadeKey): List<Handle> = with(key) {
    madeHandlesFound.add()
    val made = Making(feature, scene)
    when (val definition = feature.definition) {
        is RevolveFeature -> listOfNotNull(turn?.let { made.turnOf(definition, parameters, it) })
        is PatternFeature -> made.repeatsOf(definition, parameters)
        is ShellFeature -> made.wallsOf(definition, parameters)
        is BlendFeature -> made.blendsOf(definition, parameters, held)
        is SweepFeature -> listOfNotNull(path?.let { made.portionOf(definition, parameters, it) })
        is ConstructionFeature -> listOfNotNull((definition.datum as? Datum.AtAngle)?.let { PlaneAtAngle.ringOf(it, parameters) })
        else -> emptyList()
    }
}

/** What [feature] made in [scene], its faces found by their names, which start with the feature's id. */
private class Making(private val feature: Feature, private val scene: Scene) {
    /** The face named [name] of the body [body], as drawn. */
    private fun face(body: String, name: String) = scene.keyNamed(body, FaceName(name))?.let(scene::meshOf)

    /**
     * The face a blend's face lies beside, named [name] as it was when the blend was made: that face, or where a later
     * feature cut or split it, its piece nearest [at].
     */
    private fun side(body: String, name: String, at: Vec3) = face(body, name)
        ?: scene.body(body)?.mesh?.faces?.filter { baseOf(it.face.name).value == name }
            ?.minByOrNull { piece -> piece.face.surface.let { it.point(it.parameters(at)) }.distanceTo(at) }

    private fun meshes(prefix: String, suffix: String = ""): List<Pair<SceneBody, FaceMesh>> = scene.bodies.flatMap { body ->
        body.mesh.faces.filter { it.face.name.value.startsWith(prefix) && it.face.name.value.endsWith(suffix) }.map { body to it }
    }

    /**
     * The points of the faces whose names start with [prefix], where each body is drawn: a pattern's copy is its source's
     * solid plus its place, its mesh standing where the solid does.
     */
    @OptIn(MeshPlacing::class)
    private fun points(prefix: String) = scene.bodies.flatMap { body ->
        body.mesh.faces.filter { it.face.name.value.startsWith(prefix) }.flatMap { it.positions.map(body::placed) }
    }

    /** A revolve's angle, on its end, where it turns short of a whole turn: round the axis as far as a whole turn. */
    fun turnOf(definition: RevolveFeature, parameters: Map<String, Quantity>, axis: Pair<Vec3, Vec3>): Handle? {
        val angle = quantityOf(definition.angle, parameters, Dimension.ANGLE)?.value ?: return null
        val end = meshes("${feature.id.value}.", ".end").firstOrNull() ?: return null
        val (at, out) = arrowOn(end.first, end.second) ?: return null
        val radius = radiusOf(at, axis).takeIf { it > Tolerance.DEFAULT.linear } ?: return null
        val term = numberTermOf(Target.Size(SizeField.ANGLE), definition.angle, parameters, 1.0 / radius, Dimension.ANGLE) ?: return null
        val says = { length: Double -> startingAngle(length / radius) }
        return Handle(
            HandleName.ANGLE,
            at,
            out,
            radius * angle,
            Moves.Numbers(listOf(term.copy(writing = ::startingAngle))),
            reach = radius * ANGLE_STEP..radius * FULL_TURN,
            says = says,
        )
    }

    /**
     * A sweep's portion, on its end where its path is open: dragged along the way the end faces, each millimetre the
     * path's [length]'s share of it, as far as the whole path.
     */
    fun portionOf(definition: SweepFeature, parameters: Map<String, Quantity>, length: Double): Handle? {
        if (length <= Tolerance.DEFAULT.linear) return null
        val portion = quantityOf(definition.portion, parameters, Dimension.NONE)?.value ?: return null
        val end = meshes("${feature.id.value}.", ".end").firstOrNull() ?: return null
        val (at, out) = arrowOn(end.first, end.second) ?: return null
        val term = numberTermOf(Target.Size(SizeField.PORTION), definition.portion, parameters, 1.0 / length, Dimension.NONE) ?: return null
        return Handle(
            HandleName.PORTION,
            at,
            out,
            length * portion,
            Moves.Numbers(listOf(term.copy(writing = Units::share))),
            reach = length * PORTION_STEP..length,
            says = { Units.share(it / length) },
        )
    }

    /** A pattern's spacing or angle and its count, along its axis or round it. */
    fun repeatsOf(definition: PatternFeature, parameters: Map<String, Quantity>): List<Handle> {
        val count = quantityOf(definition.count, parameters, Dimension.NONE)?.value?.roundToInt()?.takeIf { it >= 2 } ?: return emptyList()
        val first = points("${feature.id.value}.2.").ifEmpty { return emptyList() }
        val copies = CopiesMade(definition.count, count, first, points("${feature.id.value}.$count.").ifEmpty { first })
        return when (val placement = definition.placement) {
            is Placement.Along -> along(definition.source, placement, parameters, copies)
            is Placement.Around -> around(placement, parameters, copies)
            is Placement.Path -> path(definition, placement, parameters, copies)
        }
    }

    /**
     * A pattern along a path: its count, and its distance where it has one, on its last copy, the way the copies run
     * there, from the copy before it (the source's own volume where there are two).
     */
    private fun path(
        definition: PatternFeature,
        placement: Placement.Path,
        parameters: Map<String, Quantity>,
        copies: CopiesMade,
    ): List<Handle> {
        val before = points(if (copies.count > 2) "${feature.id.value}.${copies.count - 1}." else "${definition.source.value}.")
        if (before.isEmpty()) return emptyList()
        val (from, to) = middleOf(before) to middleOf(copies.last)
        val step = (to - from).length.takeIf { it > Tolerance.DEFAULT.linear } ?: return emptyList()
        val out = (to - from) / step
        val distance = placement.distance?.let { written ->
            numberTermOf(Target.Size(SizeField.DISTANCE), written, parameters, 1.0, Dimension.LENGTH)?.let { term ->
                Handle(HandleName.DISTANCE, to, out, term.value, Moves.Numbers(listOf(term)), reach = step..Double.MAX_VALUE)
            }
        }
        return listOfNotNull(distance, countHandle(copies, parameters, copies.last.maxBy { it dot out } to out, step))
    }

    private fun along(source: FeatureId, placement: Placement.Along, parameters: Map<String, Quantity>, copies: CopiesMade): List<Handle> {
        val spacing = quantityOf(placement.spacing, parameters, Dimension.LENGTH)?.value?.takeIf { it != 0.0 } ?: return emptyList()
        // Along a line on the model, the way the copies go is read off them: from the first to the last.
        val out = if (placement.along == null) {
            directionOf(placement.axis) * sign(spacing)
        } else {
            firstStepOf(scene, feature.id, source)
                ?: (middleOf(copies.last) - middleOf(copies.first)).takeIf { copies.count > 2 && it.length > 0.0 }?.normalized()
                ?: return emptyList()
        }
        val step = abs(spacing)
        val spaced = numberTermOf(Target.Size(SizeField.SPACING), placement.spacing, parameters, sign(spacing), Dimension.LENGTH)
            ?.let {
                Handle(
                    HandleName.SPACING,
                    middleOf(copies.first),
                    out,
                    step,
                    Moves.Numbers(listOf(it)),
                    reach =
                    ANGLE_STEP..Double.MAX_VALUE,
                )
            }
        return listOfNotNull(spaced, countHandle(copies, parameters, copies.last.maxBy { it dot out } to out, step))
    }

    private fun around(placement: Placement.Around, parameters: Map<String, Quantity>, copies: CopiesMade): List<Handle> {
        val count = copies.count
        val angle = quantityOf(placement.angle, parameters, Dimension.ANGLE)?.value?.takeIf { it != 0.0 }
        val origin = placement.origin.mapNotNull { quantityOf(it, parameters, Dimension.LENGTH)?.value }
        if (angle == null || origin.size < AXES) return emptyList()
        val axis = Vec3(origin[0], origin[1], origin[2]) to directionOf(placement.axis) * sign(angle)
        val middle = middleOf(copies.last)
        val radius = radiusOf(middle, axis).takeIf { it > Tolerance.DEFAULT.linear } ?: return emptyList()
        val out = (axis.second cross (middle - axis.first)).normalized()
        val turn = abs(angle).coerceAtMost(FULL_TURN)
        val whole = abs(turn - FULL_TURN) <= Tolerance.DEFAULT.angular
        val step = radius * (if (whole) turn / count else turn / (count - 1))
        // Round less than a whole turn, the last copy ends the angle; round a whole turn the copies share it.
        val turned = numberTermOf(Target.Size(SizeField.ANGLE), placement.angle, parameters, sign(angle) / radius, Dimension.ANGLE)
            ?.takeIf { !whole }
            ?.let {
                Handle(
                    HandleName.ANGLE,
                    middle,
                    out,
                    radius * turn,
                    Moves.Numbers(listOf(it.copy(writing = ::startingAngle))),
                    reach = radius * ANGLE_STEP..radius * FULL_TURN,
                    says = { length -> startingAngle(length / radius) },
                )
            }
        return listOfNotNull(turned, countHandle(copies, parameters, copies.last.maxBy { it dot out } to out, step))
    }

    /** A pattern's count, on the far side of its last copy, [arrow] where it stands and its way out: each [step] one more copy. */
    private fun countHandle(copies: CopiesMade, parameters: Map<String, Quantity>, arrow: Pair<Vec3, Vec3>, step: Double): Handle? {
        val (at, out) = arrow
        val count = copies.count
        val term = numberTermOf(Target.Size(SizeField.COUNT), copies.written, parameters, 1.0 / step, Dimension.NONE) ?: return null
        val whole = { value: Double -> "${max(2, value.roundToInt())}" }
        return Handle(
            HandleName.COUNT,
            at,
            out,
            step * count,
            Moves.Numbers(listOf(term.copy(writing = whole))),
            reach = step * 2..Double.MAX_VALUE,
            says = { length -> whole(length / step) },
        )
    }

    /** A shell's thickness on each wall it made, out into the hollow as the walls grow thicker. */
    fun wallsOf(definition: ShellFeature, parameters: Map<String, Quantity>): List<Handle> {
        val thickness = quantityOf(definition.thickness, parameters, Dimension.LENGTH)?.value ?: return emptyList()
        val term = numberTermOf(Target.Size(SizeField.THICKNESS), definition.thickness, parameters, 1.0, Dimension.LENGTH)
            ?: return emptyList()
        return meshes("${feature.id.value}.").mapNotNull { (body, wall) ->
            arrowOn(body, wall)?.let { (at, out) ->
                Handle(HandleName.THICKNESS, at, out, thickness, Moves.Numbers(listOf(term)), reach = ANGLE_STEP..Double.MAX_VALUE)
            }
        }
    }

    /**
     * The faces of the blend, each with the names of the two faces it lies between: those it made, named after it, and
     * those of a file's solid it holds, [held], which keep the solid's names and are found among the solid's.
     */
    private fun blendFaces(held: Map<FaceName, Pair<FaceName, FaceName>>): List<Pair<MadeFaces.Made, List<String>?>> {
        val prefix = "${feature.id.value}["
        val own = MadeFaces.of(scene).of(feature.id).filter { it.mesh.face.name.value.startsWith(prefix) }
            .map { it to sidesOf(it.mesh.face.name.value.removePrefix(prefix)) }
        val filed = held.keys.mapTo(HashSet()) { makerOf(it) }.let { MadeFaces.of(scene).of(it) }
            .mapNotNull { found -> held[found.mesh.face.name]?.let { (a, b) -> found to listOf(a.value, b.value) } }
        return own + filed
    }

    /**
     * A blend's size on each face it made or holds of a file's solid ([blendFaces]), its arrow always out of the solid, as
     * every face's is. Where the edge it rounds stood out, the face comes out to that edge as the size shrinks to nothing;
     * in a corner within, it comes out as the size grows. A face of a blend lies between the two
     * faces it is named after; with α the angle between those, its middle stands cos(α/2) of a chamfer's distance from
     * the edge and 1/sin(α/2) − 1 of a fillet's radius, so each millimetre it is dragged sets the size by the inverse.
     */
    fun blendsOf(definition: BlendFeature, parameters: Map<String, Quantity>, held: Map<FaceName, Pair<FaceName, FaceName>>): List<Handle> {
        val (name, field) = when (definition.shape) {
            BlendShape.FILLET -> HandleName.RADIUS to SizeField.RADIUS
            BlendShape.CHAMFER -> HandleName.DISTANCE to SizeField.DISTANCE
        }
        return blendFaces(held)
            .mapNotNull { (found, sides) ->
                val (body, made) = found.body.id to found.mesh
                // On a half a cut divided and the user unlinked, the half's own size (owner, 2026-11-19).
                val forked = halfOf(definition, found.body.body, made.face)
                val written = definition.sizeAt(forked)
                val size = quantityOf(written, parameters, Dimension.LENGTH)?.value ?: return@mapNotNull null
                val (at, normal) = arrowOn(made) ?: return@mapNotNull null
                val (first, second) = sides
                    ?.map { side ->
                        side(body, side, at)?.face?.let { it to it.surface.point(it.surface.parameters(at)) }
                            ?: return@mapNotNull null
                    }
                    ?: return@mapNotNull null
                val (n1, n2) = first.first.normalAt(first.second) to second.first.normalAt(second.second)
                val half = (PI - acos((n1 dot n2).coerceIn(-1.0, 1.0))) / 2
                val (other, distance) = otherSize(definition, forked, size, parameters) ?: return@mapNotNull null
                val share = when (definition.shape) {
                    BlendShape.FILLET -> 1 / sin(half) - 1
                    BlendShape.CHAMFER -> chamferShare(half, size, distance)
                }.takeIf { it > Tolerance.DEFAULT.angular } ?: return@mapNotNull null
                // Below the plane of a face it meets, the edge stood out: the size shrinks as the face comes out.
                val rate = if ((at - first.second) dot n1 > 0.0) share else -share
                val target = field.targetAt(forked)
                val terms = if (other == null) {
                    listOf(numberTermOf(target, written, parameters, 1 / rate, Dimension.LENGTH) ?: return@mapNotNull null)
                } else {
                    listOf(
                        distanceTerm(target, written, size, 1 / rate),
                        distanceTerm(SizeField.SECOND_DISTANCE.targetAt(forked), other, distance, distance / size / rate),
                    )
                }
                val (drawnAt, drawnOut) = drawnOn(body, made.face.name, at, normal)
                Handle(
                    name,
                    drawnAt,
                    drawnOut,
                    size * rate,
                    Moves.Numbers(terms),
                    reach = onFrom(ANGLE_STEP * rate),
                    says = { length -> startingSize(length / rate) },
                    sized = { typed -> typed * rate },
                )
            }
    }

    // A chamfer's second distance as written, where it has one, with its value; else the first's value.
    private fun otherSize(
        blend: BlendFeature,
        half: FaceReference?,
        size: Double,
        parameters: Map<String, Quantity>,
    ): Pair<String?, Double>? {
        val written = blend.otherDistance(half).takeIf { blend.shape == BlendShape.CHAMFER && it.isNotBlank() } ?: return null to size
        return quantityOf(written, parameters, Dimension.LENGTH)?.let { written to it.value }
    }

    /** [at] and [out], worked out where [body]'s solid stands, where the scene draws its face [face]. */
    private fun drawnOn(body: String, face: FaceName, at: Vec3, out: Vec3): Pair<Vec3, Vec3> =
        scene.keyNamed(body, face)?.let { it.drawnAt(at) to it.drawnAlong(out) } ?: (at to out)
}

/**
 * The names of the two faces a blend's face lies between, from its name after the blend's id and its opening bracket:
 * `first|second]`, either of which may hold brackets of its own; null where it is not named so.
 */
internal fun sidesOf(named: String): List<String>? {
    var depth = 0
    var bar = -1
    named.forEachIndexed { index, char ->
        when {
            char == '[' -> depth++
            char == ']' && depth == 0 -> return if (bar < 0) null else listOf(named.substring(0, bar), named.substring(bar + 1, index))
            char == ']' -> depth--
            char == '|' && depth == 0 -> bar = index
        }
    }
    return null
}

// The altitude of the bevel triangle divided by its first distance.
private fun chamferShare(half: Double, first: Double, second: Double): Double =
    if (first == second) cos(half) else second * sin(2 * half) / hypot((first - second) * cos(half), (first + second) * sin(half))

private fun distanceTerm(target: Target, written: String, value: Double, rate: Double): Term =
    Term(target, value, rate, writing = { wanted -> scaledDistance(written, wanted / value) })

/** A pattern's copies: its count as [written] and as it is, and the points of its first copy and of its last. */
private class CopiesMade(val written: String, val count: Int, val first: List<Vec3>, val last: List<Vec3>)

/** The lengths from [least] on, away from nothing: up from one above it, down from one below. */
private fun onFrom(least: Double) = if (least < 0.0) -Double.MAX_VALUE..least else least..Double.MAX_VALUE

/** Where an arrow stands on [face], its middle, and its outward normal there. */
private fun arrowOn(face: FaceMesh): Pair<Vec3, Vec3>? {
    val at = middleOf(face.face, face) ?: return null
    return at to face.face.normalAt(at)
}

/** [arrowOn] [face] of [body], where the body is drawn: its mesh stands where its solid does. */
@OptIn(MeshPlacing::class)
private fun arrowOn(body: SceneBody, face: FaceMesh): Pair<Vec3, Vec3>? =
    arrowOn(face)?.let { (at, out) -> body.placed(at) to body.placedAlong(out) }

private fun middleOf(points: List<Vec3>): Vec3 = points.fold(Vec3.ZERO) { sum, point -> sum + point } / points.size.toDouble()

/** How far [point] is from the line [axis], a point on it and its direction. */
private fun radiusOf(point: Vec3, axis: Pair<Vec3, Vec3>): Double {
    val (on, along) = axis
    val offset = point - on
    return (offset - along * (offset dot along)).length
}

/**
 * A term for [number], written as [expression] with [parameters], a quantity of [dimension]: the parameter it names,
 * the number itself, or null for a formula, which a drag cannot set.
 */
internal fun numberTermOf(
    number: Target,
    expression: String,
    parameters: Map<String, Quantity>,
    perMillimetre: Double,
    dimension: Dimension,
): Term? {
    val typed = expression.trim()
    val value = quantityOf(typed, parameters, dimension)?.value ?: return null
    return when {
        typed in parameters -> Term(Target.Parameter(typed), value, perMillimetre, own = number)
        quantityOf(typed, emptyMap(), dimension) != null -> Term(number, value, perMillimetre)
        else -> null
    }
}

private fun directionOf(axis: Axis): Vec3 = when (axis) {
    Axis.X -> Vec3.X
    Axis.Y -> Vec3.Y
    Axis.Z -> Vec3.Z
}

private const val FULL_TURN = 2 * PI

// The coordinates of a point.
private const val AXES = 3

// The least a turn, a spacing or a wall drags to: a hundredth, of a radian or of a millimetre.
private const val ANGLE_STEP = 0.01

// The least share of its path a sweep's portion drags to.
private const val PORTION_STEP = 0.001

/**
 * [this] handle, marked [Handle.locked] where it would set a parameter named in [locked]: it is shown and held as any,
 * but a locked parameter changes only where it is edited itself, so a drag of a size it gives neither changes it nor
 * leaves its link; let go, the heads-up place offers to unlock it.
 */
internal fun Handle.lockedBy(locked: Set<String>): Handle {
    val terms = (moves as? Moves.Numbers)?.terms ?: return this
    val parameter = terms.firstNotNullOfOrNull { term -> (term.number as? Target.Parameter)?.name?.takeIf { it in locked } }
        ?: return this
    return Handle(
        name, at, direction, length, moves, axis, start, lying, free, gizmoAxis, reach, says, ring,
        locked = parameter, of = of, turning = turning,
    )
}

/**
 * [this] handle setting, for each parameter it would set that is not its element's own by [owns], given the feature
 * that names it where that is another's than the handle's, the element's own number.
 */
internal fun Handle.owning(owns: (FeatureId?, String) -> Boolean): Handle {
    // A locked parameter's handle sets nothing, so it is never turned to set the element's own number instead.
    if (locked != null) return this
    val terms = (moves as? Moves.Numbers)?.terms ?: return this
    val kept = terms.map { term ->
        val own = term.own
        val parameter = term.number as? Target.Parameter
        if (own != null && parameter != null && !owns((own as? Target.Of)?.feature, parameter.name)) term.copy(number = own) else term
    }
    return if (kept ==
        terms
    ) {
        this
    } else {
        copying(moves = Moves.Numbers(kept))
    }
}
