package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.code.parseMaths
import dittocad.code.readNames
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.constraints.SketchRelation
import dittocad.constraints.SketchSolution
import dittocad.constraints.SketchSolver
import dittocad.constraints.SketchSystem
import dittocad.constraints.pointsReadBy
import dittocad.kernel.construct.Drawn
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Region
import dittocad.kernel.construct.RegionMemory
import dittocad.kernel.construct.Regions
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.found
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.exact.Predicates
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.offsetInPlane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.EquationCurve
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/**
 * Where a solved sketch's points and the radii of its circles and arcs are, in its plane, the points each curve a
 * formula draws runs through, from its start to its end, and the spline through them that bounds its regions; and the
 * [wholes] that splines on an edge or offset run along, which they can be extended to.
 */
class SketchGeometry(
    val points: Map<SketchPointId, Vec2>,
    val radii: Map<SketchCurveId, Double>,
    val traces: Map<SketchCurveId, List<Vec2>> = emptyMap(),
    val splines: Map<SketchCurveId, BSplineCurve> = emptyMap(),
    val texts: Map<String, TextPlace> = emptyMap(),
    val wholes: Map<SketchCurveId, BSplineCurve> = emptyMap(),
    /** Each free point's height off the plane, as solved; a flat point has none. */
    val heights: Map<SketchPointId, Double> = emptyMap(),
) {
    /** Point [id] in the sketch's own axes, a free one at its height; null where the sketch has no such point. */
    fun at(id: SketchPointId): Vec3? = points[id]?.let { Vec3(it.x, it.y, heights[id] ?: 0.0) }

    /** The middle of its points, in its plane: sizes are set off away from it, and an extrusion of it is sized from it. */
    val middle: Vec2 get() = points.values.fold(Vec2(0.0, 0.0)) { sum, point -> sum + point } * (1.0 / points.size)
}

/** [point] of a sketch drawn in [frame], in model space. */
fun lifted(frame: Frame, point: Vec2): Vec3 = frame.toWorld(Vec3(point.x, point.y, 0.0))

/**
 * What the sketch's links hold, in its own axes, as the evaluation finds them among the bodies: each linked point where
 * its link puts it, and each linked line's way. A flat point is held where its place is seen square onto the plane.
 */
data class SketchHolds(val points: Map<SketchPointId, Vec3> = emptyMap(), val ways: Map<SketchCurveId, Vec3> = emptyMap()) {
    val isEmpty: Boolean get() = points.isEmpty() && ways.isEmpty()

    companion object {
        val NONE = SketchHolds()
    }
}

/**
 * How far a solved sketch is from fully defined: the ways it can still move, and the points and curves that can; and
 * which ways each free point can go, [motions]: one direction, along a line, or both axes, anywhere in the plane.
 */
class SketchFreedom(
    val count: Int,
    val points: Set<SketchPointId>,
    val curves: Set<SketchCurveId>,
    val motions: Map<SketchPointId, List<Vec2>> = emptyMap(),
)

/**
 * A region a sketch's curves bound, by its [name]: its corners' ids round its outside, or its circle's id. The sketch
 * swept as a whole sweeps the regions it fills ([filled]): a loop's inside is a hole through the region round it, and a
 * region to pick on its own.
 */
data class SketchRegion(val name: String, val profile: Profile, val filled: Boolean) {
    /** The corners the region's outside runs through, by name, or its circle. */
    val corners: Set<String> get() = cornersNamed(name)

    internal companion object {
        /** The corners, or the circle, that region name [name] is made of. */
        fun cornersNamed(name: String): Set<String> = name.substringBefore(ARCS).split(CORNERS).toSet()
    }
}

/** A sketch's regions, each [found] under its name now, and by a name none has now, what became of it ([followed]). */
private class SketchRegions(private val found: List<SketchRegion>, private val followed: (String) -> List<String>) :
    AbstractList<SketchRegion>() {
    override val size: Int get() = found.size

    override fun get(index: Int): SketchRegion = found[index]

    // What each name asked for became, found once: a new map each time, so whoever reads it reads one that stays.
    private var became: Map<String, List<String>> = emptyMap()

    fun nowNamed(gone: String): List<String> = became[gone] ?: followed(gone).also { became = became + (gone to it) }
}

/**
 * The regions among these that a sweep of [picked] sweeps: those it names, or what became of them where a curve dragged
 * across cuts them or a line was drawn anew; or naming none (null), those the sketch fills.
 */
fun List<SketchRegion>.swept(picked: List<String>?): List<SketchRegion> {
    if (picked == null) return filter { it.filled }
    val named = filter { it.name in picked }
    if (this !is SketchRegions || named.size == picked.size) return named
    val now = picked.flatMapTo(LinkedHashSet()) { name -> if (named.any { it.name == name }) listOf(name) else nowNamed(name) }
    return filter { it.name in now }
}

/**
 * A sketch as solved: its plane's [frame], where everything is, how much can still move, the constraints, by index, that
 * others already imply or that cannot all hold, and the regions its loops bound.
 */
class SolvedSketch(
    val frame: Frame,
    val geometry: SketchGeometry,
    val freedom: SketchFreedom,
    val redundant: Set<Int>,
    val conflicting: Set<Int>,
    val regions: Outcome<List<SketchRegion>>,
    val unsettled: Boolean = false,
    internal val regionFailures: List<Failure> = emptyList(),
) {
    /** What is wrong with the sketch as a whole: constraints that cannot all hold, or that solving could not settle. */
    val problem: Problem? get() = conflictProblem(conflicting, unsettled)
}

/** The problem a solved sketch has wherever it is placed: constraints that cannot all hold, or that did not settle. */
fun conflict(solve: SketchSolve): Problem? = conflictProblem(solve.conflicting, solve.unsettled)

/**
 * Why [constraints], by index, are a problem: they cannot all hold, or, where [unsettled], solving them from where the
 * sketch is drawn did not settle; and what to do. Null for none.
 */
private fun conflictProblem(constraints: Set<Int>, unsettled: Boolean): Problem? = constraints.takeIf { it.isNotEmpty() }?.let {
    val named = it.sorted().joinToString { index -> "#${index + 1}" }
    if (unsettled) {
        Problem(
            "solving constraints $named did not settle from where the sketch is drawn",
            remedy = "drag their points nearer where the constraints put them, or remove one of them",
        )
    } else {
        Problem("constraints $named cannot all hold", remedy = "remove one of them, or change a size")
    }
}

/** Why a sketch could not be set up to solve: a size that does not evaluate, or a constraint on something it lacks. */
class SketchSetupFailure(val problem: Problem) : Exception(problem.message)

/**
 * A sketch solved in its own plane, before it is placed anywhere: where everything is, how much can still move, the
 * constraints that repeat others or cannot all hold; and, [on] a plane, the regions its loops bound there.
 */
class SketchSolve(
    private val sketch: SketchDefinition,
    val geometry: SketchGeometry,
    val freedom: SketchFreedom,
    val redundant: Set<Int>,
    val conflicting: Set<Int>,
    private val memory: RegionMemory? = null,
    val unsettled: Boolean = false,
) {
    // The last frame it was placed in and what it was there: shown and swept in one frame, its regions are found once.
    private var placed: SolvedSketch? = null

    fun on(frame: Frame): SolvedSketch = placed?.takeIf { it.frame == frame }
        ?: placedOn(frame).also { placed = it }

    private fun placedOn(frame: Frame): SolvedSketch {
        val result = regionsOf(sketch, geometry, memory)
        val regions = when (val found = result.regions) {
            is Outcome.Done -> Outcome.Done(SketchRegions(found.value) { gone -> followed(gone, sketch, geometry, found.value) })
            is Outcome.Failed -> Outcome.Failed(found.failure.copy(at = found.failure.at.map(frame::toWorld)))
        }
        return SolvedSketch(frame, geometry, freedom, redundant, conflicting, regions, unsettled, result.problems)
    }
}

/**
 * The plane a sketch on a principal plane is drawn in, its origin evaluated with [parameters]; null for a sketch placed
 * in another's frame, on a face, on a construction plane or on a frozen plane.
 */
fun planeOf(sketch: SketchDefinition, parameters: Map<String, Quantity>): Frame? {
    if (listOf(sketch.face, sketch.on, sketch.parent, sketch.faceLink, sketch.fixed).any { it != null }) return null
    return frameOn(sketch.plane, offsetOf(sketch, parameters))
}

/** A sketch's origin evaluated with [parameters]: where it lies, or in a frame it is placed in, where it is moved to. */
fun offsetOf(sketch: SketchDefinition, parameters: Map<String, Quantity>): Vec3 {
    val origin = sketch.origin.mapIndexed { axis, expression -> length(expression, "origin ${AXES[axis]}", parameters) }
    return Vec3(origin[0], origin[1], origin[2])
}

/** Each text of [sketch] where its anchor solved, at its height and turn (report 509). */
private fun textPlaces(sketch: SketchDefinition, points: Map<SketchPointId, Vec2>, parameters: Map<String, Quantity>) =
    sketch.texts.associate { text ->
        text.id to TextPlace(
            points.getValue(text.anchor),
            length(text.height, "text ${text.id}'s height", parameters),
            angle(text.angle, "text ${text.id}'s angle", parameters),
        )
    }

/**
 * Solves [sketch] with [parameters]' values: every size evaluated from its expression, every point solved from where it
 * is, and each curve that uses an edge of the model where [used], by the index of the constraint, says the edge lies;
 * where it says nothing of one, held where it was drawn. Throws [SketchSetupFailure] when a size or a reference cannot be
 * set up. [parts], kept from the last solve of the sketch, solves it shape by shape where it can ([SketchPartSolves]).
 */
fun solveSketch(
    sketch: SketchDefinition,
    parameters: Map<String, Quantity>,
    used: Map<Int, UsedPlace> = emptyMap(),
    memory: RegionMemory? = null,
    solver: SketchSolver = SketchSolver(),
    parts: SketchPartSolves? = null,
    holds: SketchHolds = SketchHolds.NONE,
): SketchSolve {
    // Shape by shape where it can be, so a step that moves one shape sets up and solves that one alone.
    if (used.isEmpty() && holds.isEmpty) parts?.solve(sketch, parameters, memory)?.let { return it }
    val setup = Setup(sketch, parameters, used, holds)
    val solution = solver.solve(setup.system())
    val points = (listOf(SketchPointId.ORIGIN) + sketch.points.map { it.id }).zip(solution.points).toMap()
    val heights = solution.heights.mapKeys { (index, _) -> setup.pointIds[index] }
    val radii = setup.circular.keys.associateWith { solution.radii[setup.circular.getValue(it)] }
    val ownerOf = { relation: Int -> setup.owners[relation] }
    val anchors = setup.traces.mapValues { (id, _) -> points.getValue((sketch.curvesById.getValue(id) as EquationCurve).anchor) }
    val equationTraces = setup.traces.mapValues { (id, trace) -> trace.points.map { anchors.getValue(id) + it } }
    val drawnSplines = setup.traces.mapValues { (id, trace) ->
        val anchor = anchors.getValue(id).let { Vec3(it.x, it.y, 0.0) }
        trace.spline.copy(points = trace.spline.points.map { anchor + it })
    }
    val shapes = setup.splineShapes(points)
    val splines = drawnSplines + shapes
    val traces = equationTraces + shapes.mapValues { (_, shape) -> traceOf(shape) }
    val geometry =
        SketchGeometry(points, radii, traces, splines, textPlaces(sketch, points, parameters), setup.wholeShapes(points), heights)
    // Constraints met only by drawing a line down to nothing, as level and upright on one line, cannot all hold.
    val collapsing = (solution as? SketchSolution.Solved)?.let { collapsingConstraints(sketch, points) }.orEmpty()
    return when {
        collapsing.isNotEmpty() -> SketchSolve(sketch, geometry, SketchFreedom(0, emptySet(), emptySet()), emptySet(), collapsing, memory)
        solution is SketchSolution.Solved -> SketchSolve(
            sketch,
            geometry,
            SketchFreedom(
                solution.freedom,
                solution.freePoints.map { setup.pointIds[it] }.filterNot { it == SketchPointId.ORIGIN }.toSet(),
                setup.circular.filterValues { it in solution.freeRadii }.keys,
                solution.motions.mapKeys { (point, _) -> setup.pointIds[point] }.filterKeys { it != SketchPointId.ORIGIN },
            ),
            solution.redundant.mapNotNull(ownerOf).toSet(),
            emptySet(),
            memory,
        )
        solution is SketchSolution.Conflict -> SketchSolve(
            sketch,
            geometry,
            SketchFreedom(0, emptySet(), emptySet()),
            emptySet(),
            solution.conflicting.mapNotNull(ownerOf).toSet(),
            memory,
        )
        // Where solving did not settle, the pieces that did not stay as drawn, their constraints named, as a conflict's are.
        else -> SketchSolve(
            sketch,
            geometry,
            SketchFreedom(0, emptySet(), emptySet()),
            emptySet(),
            (solution as SketchSolution.Unsettled).unsettled.mapNotNull(ownerOf).toSet(),
            memory,
            unsettled = true,
        )
    }
}

/**
 * The constraints on the lines of [sketch] that [points] solve down to nothing, though they are drawn apart: what holds
 * such a line holds it only so. None where every line drawn has a length.
 */
private fun collapsingConstraints(sketch: SketchDefinition, points: Map<SketchPointId, Vec2>): Set<Int> {
    val drawn = sketch.points.associate { it.id to Vec2(it.x, it.y) } + (SketchPointId.ORIGIN to Vec2(0.0, 0.0))
    val collapsed = sketch.curves.filterIsInstance<SketchCurve.Line>().filter { line ->
        val before = drawn[line.start]?.let { a -> drawn[line.end]?.distanceTo(a) } ?: 0.0
        val after = points[line.start]?.let { a -> points[line.end]?.distanceTo(a) } ?: before
        before > 0.0 && after <= Tolerance.DEFAULT.linear * maxOf(1.0, before)
    }
    if (collapsed.isEmpty()) return emptySet()
    return sketch.constraints.indices.filter { index -> collapsed.any { holds(sketch.constraints[index], it) } }.toSet()
}

/** Whether [constraint] holds [line]: names it, or spaces or joins its two ends. */
private fun holds(constraint: SketchConstraint, line: SketchCurve.Line): Boolean {
    val ends = setOf(line.start, line.end)
    return when (constraint) {
        is SketchConstraint.Horizontal -> constraint.line == line.id
        is SketchConstraint.Vertical -> constraint.line == line.id
        is SketchConstraint.Parallel -> line.id in setOf(constraint.a, constraint.b)
        is SketchConstraint.Perpendicular -> line.id in setOf(constraint.a, constraint.b)
        is SketchConstraint.Collinear -> line.id in setOf(constraint.a, constraint.b)
        is SketchConstraint.Equal -> line.id in setOf(constraint.a, constraint.b)
        is SketchConstraint.Angle -> line.id in setOf(constraint.a, constraint.b)
        is SketchConstraint.Tangent -> constraint.line == line.id
        is SketchConstraint.PointGap -> constraint.curve == line.id || constraint.point in ends
        is SketchConstraint.CurveGap -> line.id in setOf(constraint.a, constraint.b)
        is SketchConstraint.RoundsTouching, is SketchConstraint.Concentric -> false
        is SketchConstraint.Offset -> line.id in setOf(constraint.curve, constraint.from)
        is SketchConstraint.Symmetric -> constraint.line == line.id
        is SketchConstraint.UsesEdge -> constraint.curve == line.id
        is SketchConstraint.OnCurve -> constraint.curve == line.id
        is SketchConstraint.Midpoint -> constraint.line == line.id
        is SketchConstraint.Coincident -> setOf(constraint.a, constraint.b) == ends
        is SketchConstraint.Distance -> setOf(constraint.a, constraint.b) == ends
        is SketchConstraint.HorizontalDistance -> setOf(constraint.a, constraint.b) == ends
        is SketchConstraint.VerticalDistance -> setOf(constraint.a, constraint.b) == ends
        is SketchConstraint.Radius, is SketchConstraint.Fixed -> false
        is SketchConstraint.LinearPattern -> constraint.along == line.id
        is SketchConstraint.CircularPattern -> false
    }
}

/** A spline's shape as an edge or an offset has it: [whole], [anchor] the point that moves it, standing at [at] of it, and the [piece] of it the spline runs along. */
private class DerivedShape(val whole: BSplineCurve, val anchor: Int?, val at: Vec2, val piece: Pair<Double, Double>)

/** The stretch of [whole] [curve] runs along: its own piece, else [otherwise], else all of it. */
private fun pieceOf(curve: SketchCurve?, whole: BSplineCurve, otherwise: Pair<Double, Double>?): Pair<Double, Double> =
    (curve as? SketchCurve.Spline)?.piece?.let { (from, to) -> from to to } ?: otherwise ?: (whole.from to whole.to)

/** Each spline of [sketch] held on an edge, as the edge has it: its start where the edge starts. */
private fun edgeSplines(sketch: SketchDefinition, used: Map<Int, UsedPlace>): Map<SketchCurveId, BSplineCurve> =
    sketch.constraints.withIndex().mapNotNull { (index, constraint) ->
        (constraint as? SketchConstraint.UsesEdge)?.let { uses -> (used[index] as? UsedPlace.Curved)?.let { uses.curve to it.spline } }
    }.toMap()

/** The points a spline is drawn through: [TRACE_STEPS] along each span of its knots. */
private fun traceOf(spline: BSplineCurve): List<Vec2> {
    val spans = spline.knots.distinct().filter { it >= spline.from && it <= spline.to }
    return spans.zipWithNext().flatMap { (a, b) -> (0 until TRACE_STEPS).map { a + (b - a) * it / TRACE_STEPS } }
        .plus(spline.to).map { spline.point(it).let { p -> Vec2(p.x, p.y) } }
}

// How many points a spline is drawn through along each span of its knots.
private const val TRACE_STEPS = 24

// A place along a shape this near its end, as a share of it, is its end.
private const val SAME_PLACE = 1e-12

// How near an offset of a spline is fitted to the true offset, in millimetres.
private const val OFFSET_FIT = 1e-6

/** The names [sketch]'s sizes and origin read. */
fun namesIn(sketch: SketchDefinition): Set<String> =
    ((if (sketch.face == null && sketch.on == null) sketch.origin else emptyList()) + sketch.constraints.mapNotNull(::valueOf))
        .flatMap(::namesIn)
        .toSet() + sketch.curves.flatMap(SketchCurve::namesRead) + sketch.texts.flatMap { it.expressions }.flatMap(::namesIn)

private fun valueOf(constraint: SketchConstraint): String? = when (constraint) {
    is SketchConstraint.Distance -> constraint.value
    is SketchConstraint.HorizontalDistance -> constraint.value
    is SketchConstraint.VerticalDistance -> constraint.value
    is SketchConstraint.Radius -> constraint.value
    is SketchConstraint.Angle -> constraint.value
    is SketchConstraint.Offset -> constraint.value
    is SketchConstraint.PointGap -> constraint.value
    is SketchConstraint.CurveGap -> constraint.value
    is SketchConstraint.LinearPattern -> constraint.value
    is SketchConstraint.CircularPattern -> constraint.value
    else -> null
}

private fun namesIn(expression: String): Set<String> = parseMaths(expression).valueOrNull()?.readNames().orEmpty()

internal fun length(expression: String, what: String, parameters: Map<String, Quantity>): Double =
    measure(expression, what, parameters, Dimension.LENGTH)

/** [expression]'s value with [parameters], in radians, for [what]; a setup failure where it is not an angle. */
internal fun angle(expression: String, what: String, parameters: Map<String, Quantity>): Double =
    measure(expression, what, parameters, Dimension.ANGLE)

private fun measure(expression: String, what: String, parameters: Map<String, Quantity>, dimension: Dimension): Double =
    when (val value = evaluateExpression(expression, parameters)) {
        is Checked.Rejected -> throw SketchSetupFailure(Problem("$what '$expression': ${value.diagnostics.first().message}"))
        is Checked.Accepted -> value.value.takeIf { it.dimension == dimension }?.value
            ?.also { if (!it.isFinite()) throw SketchSetupFailure(Problem(notFinite(what, expression), remedy = NOT_FINITE_REMEDY)) }
            ?: throw SketchSetupFailure(Problem("$what '$expression' is ${value.value.dimension}, not $dimension"))
    }

/** A sketch turned into the solver's terms: points and radii by index, and each relation with the constraint it came from. */
private class Setup(
    private val sketch: SketchDefinition,
    private val parameters: Map<String, Quantity>,
    private val used: Map<Int, UsedPlace>,
    private val holds: SketchHolds = SketchHolds.NONE,
) {
    val pointIds: List<SketchPointId> = listOf(SketchPointId.ORIGIN) + sketch.points.map { it.id }

    // Each spline held on an edge, as the edge has it.
    private val edgeShapes = edgeSplines(sketch, used)

    /** Each curve a formula draws, evaluated. */
    val traces: Map<SketchCurveId, EquationTrace> =
        sketch.curves.filterIsInstance<EquationCurve>().associate { it.id to traceOf(it, parameters) }

    /**
     * Where the points are drawn, the origin first: where solving starts, and what a tangent's side is read from. The
     * ends of a curve a formula draws start where its formula puts them from its anchor, so a formula changed moves its
     * ends and leaves its anchor where it is.
     */
    private val drawn: List<Vec2> = run {
        val placed = sketch.points.associate { it.id to Vec2(it.x, it.y) } + (SketchPointId.ORIGIN to Vec2(0.0, 0.0))
        val ends = sketch.curves.filterIsInstance<EquationCurve>().flatMap { curve ->
            val anchor = placed[curve.anchor] ?: return@flatMap emptyList()
            val trace = traces.getValue(curve.id)
            listOf(curve.start to anchor + trace.start, curve.end to anchor + trace.end)
        }.toMap()
        listOf(Vec2(0.0, 0.0)) + sketch.points.map { ends[it.id] ?: Vec2(it.x, it.y) }
    }
    private val pointIndex = pointIds.withIndex().associate { (index, id) -> id to index }

    /** Each free point's height, by index: how far off the plane it is drawn. */
    private val heights: Map<Int, Double> =
        sketch.points.mapNotNull { point -> point.z?.let { pointIndex.getValue(point.id) to it } }.toMap()

    /** Point [index] where it is drawn, in the sketch's axes. */
    private fun drawn3(index: Int) = Vec3(drawn[index].x, drawn[index].y, heights[index] ?: 0.0)
    private val curves = sketch.curves.associateBy { it.id }

    /** The circles and arcs, by the index of their radius. */
    val circular: Map<SketchCurveId, Int> =
        sketch.curves.filterIsInstance<SketchCurve.Round>().withIndex().associate { (index, curve) -> curve.id to index }

    /**
     * Each spline whose shape is an edge's or an offset's, as that has it: the edge's where it stands; an offset's of
     * the shape it is drawn off as written, to the side of it its start is drawn on, moved with what moves that.
     */
    val derived: Map<SketchCurveId, DerivedShape> = sketch.constraints.withIndex().fold(
        edgeShapes.mapValues { (id, whole) -> DerivedShape(whole, null, Vec2(0.0, 0.0), pieceOf(curves[id], whole, null)) },
    ) { made, (index, constraint) ->
        val offset = constraint as? SketchConstraint.Offset
        val copy = offset?.let { curves[it.curve] } as? SketchCurve.Spline
        val from = offset?.let { curves[it.from] }
        when {
            offset == null || copy == null -> made
            from !is SketchCurve.Spline -> throw SketchSetupFailure(
                Problem("constraint #${index + 1} offsets a spline from what is not one"),
            )
            else -> {
                val source = made[from.id] ?: shapeOf(from).let { own ->
                    DerivedShape(own, point(from.start, index), own.point(own.from).let { Vec2(it.x, it.y) }, own.from to own.to)
                }
                // Its side read where the copy's start is drawn, against the shape it is drawn off as written, there.
                val standing = drawn[point(copy.start, index)] - (source.anchor?.let { drawn[it] - source.at } ?: Vec2(0.0, 0.0))
                val t = source.whole.parameter(Vec3(standing.x, standing.y, 0.0))
                val (on, runs) = source.whole.point(t) to source.whole.derivative(t)
                val side = if ((standing - Vec2(on.x, on.y)) dot Vec2(-runs.y, runs.x) >= 0.0) 1.0 else -1.0
                val whole = source.whole.offsetInPlane(size(offset.value, index) * side, Vec3.Z, OFFSET_FIT)
                made + (copy.id to DerivedShape(whole, source.anchor, source.at, pieceOf(copy, whole, source.piece)))
            }
        }
    }

    /**
     * [spline]'s ends held where its shape puts them: at an end of an edge's or an offset's whole shape, there; inside
     * it, where it was trimmed, anywhere on it, as what cut it holds it; a spline of its own shape, as far apart as that
     * puts them. [pin] holds a point of an edge's where it stands.
     */
    private fun derivedEnds(spline: SketchCurve.Spline, index: Int, pin: (Int, Vec2) -> SketchRelation?): List<SketchRelation> {
        val shape = derived[spline.id] ?: return emptyList()
        val whole = shape.whole
        return listOf(spline.start to shape.piece.first, spline.end to shape.piece.second).flatMap { (end, t) ->
            val p = point(end, index)
            val atEnd = t - whole.from <= (whole.to - whole.from) * SAME_PLACE || whole.to - t <= (whole.to - whole.from) * SAME_PLACE
            val at = whole.point(t.coerceIn(whole.from, whole.to)).let { Vec2(it.x, it.y) }
            when {
                !atEnd -> listOf(SketchRelation.OnSpline(p, shape.anchor, whole, shape.at))
                shape.anchor == null -> listOfNotNull(pin(p, at))
                else -> listOf(
                    SketchRelation.HorizontalDistance(shape.anchor, p, at.x - shape.at.x),
                    SketchRelation.VerticalDistance(shape.anchor, p, at.y - shape.at.y),
                )
            }
        }
    }

    /** A point held on [spline]: on its edge's or its offset's whole shape where it has one, else on its own, moved with its start. */
    private fun onSpline(point: Int, spline: SketchCurve.Spline, index: Int): SketchRelation.OnSpline =
        derived[spline.id]?.let { SketchRelation.OnSpline(point, it.anchor, it.whole, it.at) }
            ?: SketchRelation.OnSpline(point, point(spline.start, index), shapeOf(spline))

    /**
     * Each spline's shape, its points solved at [points]: an edge's or an offset's, moved with what moves it, cut to the
     * stretch between where its ends solved; any other's own, moved whole to where its start solved.
     */
    fun splineShapes(points: Map<SketchPointId, Vec2>): Map<SketchCurveId, BSplineCurve> =
        sketch.curves.filterIsInstance<SketchCurve.Spline>().associate { spline ->
            val shape = derived[spline.id]
            spline.id to if (shape == null) {
                shapeOf(spline, points[spline.start])
            } else {
                val moved = movedWhole(shape, points)
                val (s, t) = listOf(spline.start, spline.end).map { end ->
                    points.getValue(end).let { moved.parameter(Vec3(it.x, it.y, 0.0)) }
                }
                if (s < t) moved.between(s, t) else moved
            }
        }

    /** The whole shape of each spline on an edge or offset, moved with what moves it, the points solved at [points]: what it can run along. */
    fun wholeShapes(points: Map<SketchPointId, Vec2>): Map<SketchCurveId, BSplineCurve> =
        derived.mapValues { (_, shape) -> movedWhole(shape, points) }

    private fun movedWhole(shape: DerivedShape, points: Map<SketchPointId, Vec2>): BSplineCurve {
        val by = shape.anchor?.let { points.getValue(pointIds[it]) - shape.at } ?: Vec2(0.0, 0.0)
        return shape.whole.copy(points = shape.whole.points.map { it + Vec3(by.x, by.y, 0.0) })
    }

    // The points the edges curves use already hold, so curves meeting at a corner of the model hold it once; filled as
    // the relations are built, so declared before them.
    private val heldOnEdges = LinkedHashSet<Int>()
    private val onEdges = sketch.constraints.filterIsInstance<SketchConstraint.UsesEdge>().map { it.curve }.toSet()

    private val built: List<Pair<SketchRelation, Int?>> =
        (
            arcEnds() + equationEnds() + splineEnds() + sketch.constraints.flatMapIndexed { index, constraint ->
                relationsOf(constraint, index).map { it to index }
            }
            ).onEach { (relation, index) -> requireFlat(relation, index) } + held()

    /**
     * What the sketch's links hold: each linked point where its place is, a free one there in space, a flat one where the
     * place is seen square onto the plane; each linked line along its way, a flat one along the way as the plane sees it.
     */
    private fun held(): List<Pair<SketchRelation, Int?>> = holds.points.mapNotNull { (id, at) ->
        val point = pointIndex[id] ?: return@mapNotNull null
        (if (point in heights) SketchRelation.PinnedAt(point, at) else SketchRelation.Pinned(point, Vec2(at.x, at.y))) to null
    } + holds.ways.mapNotNull { (id, way) ->
        val line = curves[id] as? SketchCurve.Line ?: return@mapNotNull null
        val (a, b) = pointIndex[line.start] to pointIndex[line.end]
        if (a == null || b == null) return@mapNotNull null
        val seen = if (a in heights || b in heights) way else Vec3(way.x, way.y, 0.0)
        // A way square to the plane has nothing along it: a flat line is held along no way then.
        seen.takeIf { it.length > Tolerance.DEFAULT.angular }?.let { SketchRelation.AlongWay(a, b, it.normalized()) to null }
    }

    /** Whether [relation] means the same in space as on the plane, so it holds free points too. */
    private fun holdsInSpace(relation: SketchRelation): Boolean = when (relation) {
        is SketchRelation.Coincident, is SketchRelation.Distance, is SketchRelation.EqualLength, is SketchRelation.Parallel,
        is SketchRelation.Perpendicular, is SketchRelation.Angle, is SketchRelation.OnLine, is SketchRelation.Square,
        is SketchRelation.PinnedAt,
        -> true
        else -> false
    }

    /**
     * A relation that holds things within the plane, given a free point, holds it only as far as it is seen on the plane,
     * which is no relation of space: the sketch says so, naming the constraint, rather than solving it so (decision 3).
     */
    private fun requireFlat(relation: SketchRelation, constraint: Int?) {
        if (holdsInSpace(relation)) return
        val off = pointsReadBy(relation).firstOrNull { it in heights } ?: return
        val what = constraint?.let { "constraint #${it + 1}" } ?: "a circle, an arc or a curve"
        throw SketchSetupFailure(
            Problem(
                "$what holds things on the sketch's plane, and point ${pointIds[off]} is off it",
                remedy = "delete the constraint, or draw the point on the plane",
            ),
        )
    }

    /** The constraint each relation came from, by relation index: null for an arc's own. */
    val owners: List<Int?> = built.map { it.second }

    fun system() = SketchSystem(
        drawn,
        sketch.curves.filterIsInstance<SketchCurve.Round>().map(SketchCurve.Round::radius),
        setOf(0),
        built.map { it.first },
        heights,
    )

    /**
     * Each arc keeps both its ends on its circle; but an arc on an edge of the model, which holds its centre, ends and
     * radius where the edge has them: a file's arc may end a little off its circle, within the file's own tolerance, and
     * is held as written.
     */
    private fun arcEnds(): List<Pair<SketchRelation, Int?>> =
        sketch.curves.filterIsInstance<SketchCurve.Arc>().filter { it.id !in onEdges }.flatMap(::endsOnCircle)

    private fun endsOnCircle(arc: SketchCurve.Arc): List<Pair<SketchRelation, Int?>> {
        val radius = circular.getValue(arc.id)
        return listOf(
            SketchRelation.OnCircle(point(arc.start, null), point(arc.centre, null), radius) to null,
            SketchRelation.OnCircle(point(arc.end, null), point(arc.centre, null), radius) to null,
        )
    }

    /** Each curve a formula draws keeps its ends where the formula puts them from its anchor. */
    private fun equationEnds(): List<Pair<SketchRelation, Int?>> = sketch.curves.filterIsInstance<EquationCurve>().flatMap { curve ->
        val trace = traces.getValue(curve.id)
        val anchor = point(curve.anchor, null)
        listOf(curve.start to trace.start, curve.end to trace.end).flatMap { (end, at) ->
            listOf(
                SketchRelation.HorizontalDistance(anchor, point(end, null), at.x) to null,
                SketchRelation.VerticalDistance(anchor, point(end, null), at.y) to null,
            )
        }
    }

    /** Each spline that uses no edge keeps its ends as far apart as its shape puts them: it moves whole, its shape its own. */
    private fun splineEnds(): List<Pair<SketchRelation, Int?>> {
        // One on an edge is held by it, and an offset's copy by what it copies.
        val held = sketch.constraints.filterIsInstance<SketchConstraint.UsesEdge>().map { it.curve }.toSet() + derived.keys
        return sketch.curves.filterIsInstance<SketchCurve.Spline>().filter { it.id !in held }.flatMap { spline ->
            val (first, last) = spline.controls.first() to spline.controls.last()
            val (start, end) = point(spline.start, null) to point(spline.end, null)
            listOf(
                SketchRelation.HorizontalDistance(start, end, last[0] - first[0]) to null,
                SketchRelation.VerticalDistance(start, end, last[1] - first[1]) to null,
            )
        }
    }

    private fun point(id: SketchPointId, constraint: Int?): Int = pointIndex[id] ?: throw SketchSetupFailure(
        Problem("${constraint?.let { "constraint #${it + 1}" } ?: "a curve"} refers to point $id, which the sketch does not have"),
    )

    private fun line(id: SketchCurveId, constraint: Int): Pair<Int, Int> = when (val curve = curves[id]) {
        is SketchCurve.Line -> point(curve.start, constraint) to point(curve.end, constraint)
        null -> missing(id, constraint)
        else -> throw SketchSetupFailure(Problem("constraint #${constraint + 1} wants $id to be a line"))
    }

    /** A circle's or an arc's centre point and radius index. */
    private fun round(id: SketchCurveId, constraint: Int): Pair<Int, Int> = when (val curve = curves[id]) {
        is SketchCurve.Round -> point(curve.centre, constraint) to circular.getValue(id)
        null -> missing(id, constraint)
        else -> throw SketchSetupFailure(Problem("constraint #${constraint + 1} wants $id to be a circle or an arc"))
    }

    private fun missing(id: SketchCurveId, constraint: Int): Nothing =
        throw SketchSetupFailure(Problem("constraint #${constraint + 1} refers to curve $id, which the sketch does not have"))

    private fun size(value: String, constraint: Int) = length(value, "constraint #${constraint + 1}", parameters)

    private fun relationsOf(constraint: SketchConstraint, index: Int): List<SketchRelation> = when (constraint) {
        is SketchConstraint.Coincident -> listOf(SketchRelation.Coincident(point(constraint.a, index), point(constraint.b, index)))
        is SketchConstraint.Horizontal -> line(constraint.line, index).let { (a, b) -> listOf(SketchRelation.Horizontal(a, b)) }
        is SketchConstraint.Vertical -> line(constraint.line, index).let { (a, b) -> listOf(SketchRelation.Vertical(a, b)) }
        is SketchConstraint.Parallel -> {
            val (a, b) = line(constraint.a, index)
            val (c, d) = line(constraint.b, index)
            listOf(SketchRelation.Parallel(a, b, c, d))
        }
        is SketchConstraint.Offset -> offset(constraint, index)
        is SketchConstraint.Symmetric -> line(constraint.line, index).let { (a, b) ->
            listOf(SketchRelation.Symmetric(point(constraint.a, index), point(constraint.b, index), a, b))
        }
        is SketchConstraint.Collinear -> {
            val (a, b) = line(constraint.a, index)
            val (c, d) = line(constraint.b, index)
            listOf(c, d).filterNot { it == a || it == b }.map { SketchRelation.OnLine(it, a, b) }
        }
        is SketchConstraint.Perpendicular -> {
            val (a, b) = line(constraint.a, index)
            val (c, d) = line(constraint.b, index)
            listOf(SketchRelation.Perpendicular(a, b, c, d))
        }
        is SketchConstraint.Equal -> listOf(equal(constraint, index))
        is SketchConstraint.OnCurve -> listOf(onCurve(constraint, index))
        // On the line through its ends, as far from one as from the other: halfway between them.
        is SketchConstraint.Midpoint -> line(constraint.line, index).let { (a, b) ->
            val middle = point(constraint.point, index)
            listOf(SketchRelation.OnLine(middle, a, b), SketchRelation.EqualLength(a, middle, middle, b))
        }
        is SketchConstraint.Tangent, is SketchConstraint.RoundsTouching, is SketchConstraint.Concentric, is SketchConstraint.PointGap,
        is SketchConstraint.CurveGap,
        -> betweenCurves(constraint, index)
        is SketchConstraint.Fixed -> point(constraint.point, index).let {
            listOf(if (it in heights) SketchRelation.PinnedAt(it, drawn3(it)) else SketchRelation.Pinned(it, drawn[it]))
        }
        is SketchConstraint.Distance -> listOf(
            SketchRelation.Distance(point(constraint.a, index), point(constraint.b, index), size(constraint.value, index)),
        )
        is SketchConstraint.HorizontalDistance ->
            listOf(SketchRelation.HorizontalDistance(point(constraint.a, index), point(constraint.b, index), size(constraint.value, index)))
        is SketchConstraint.VerticalDistance ->
            listOf(SketchRelation.VerticalDistance(point(constraint.a, index), point(constraint.b, index), size(constraint.value, index)))
        is SketchConstraint.Radius -> listOf(SketchRelation.Radius(round(constraint.curve, index).second, size(constraint.value, index)))
        is SketchConstraint.Angle -> {
            val (a, b) = line(constraint.a, index)
            val (c, d) = line(constraint.b, index)
            val value = angle(constraint.value, "constraint #${index + 1}", parameters)
            listOf(SketchRelation.Angle(a, b, c, d, turnFor(drawn[a], drawn[b], drawn[c], drawn[d], value)))
        }
        is SketchConstraint.UsesEdge -> usesEdge(constraint, index)
        is SketchConstraint.LinearPattern -> linearPattern(constraint, index)
        is SketchConstraint.CircularPattern -> circularPattern(constraint, index)
    }

    /**
     * Each copy's points [LinearPattern.value] a step on from the copy before, the first from the points copied: along
     * its line, or along X with no step across it.
     */
    private fun linearPattern(pattern: SketchConstraint.LinearPattern, index: Int): List<SketchRelation> {
        val step = size(pattern.value, index)
        val along = pattern.along?.let { line(it, index) }
        return copiedPoints(pattern.points, pattern.copies, index).flatMap { (from, to, times) ->
            val distance = step * times
            along?.let { (a, b) -> listOf(SketchRelation.Stepped(from, to, a, b, distance)) } ?: listOf(
                SketchRelation.HorizontalDistance(from, to, distance),
                SketchRelation.VerticalDistance(from, to, 0.0),
            )
        }
    }

    /** Each copy's points turned [CircularPattern.value] anticlockwise about the centre from the copy before. */
    private fun circularPattern(pattern: SketchConstraint.CircularPattern, index: Int): List<SketchRelation> {
        val turn = angle(pattern.value, "constraint #${index + 1}", parameters)
        val centre = point(pattern.centre, index)
        return copiedPoints(pattern.points, pattern.copies, index).map { (from, to, times) ->
            SketchRelation.Turned(from, to, centre, turn * times)
        }
    }

    /**
     * Each point copied, its copy and which copy it is, counted from 1, as the solver numbers points. A copy taken out
     * leaves its place empty, so the copies after it keep their step.
     */
    private fun copiedPoints(points: List<SketchPointId>, copies: List<List<SketchPointId>>, index: Int): List<Triple<Int, Int, Int>> {
        if (copies.any { it.isNotEmpty() && it.size != points.size }) {
            throw SketchSetupFailure(Problem("constraint #${index + 1} copies ${points.size} points, but not every copy has as many"))
        }
        val from = points.map { point(it, index) }
        return copies.withIndex().flatMap { (n, copy) -> copy.mapIndexed { i, to -> Triple(from[i], point(to, index), n + 1) } }
    }

    /** A point held on a line, on a circle's or an arc's round, or on a spline, as the edge it uses has it where it uses one. */
    private fun onCurve(constraint: SketchConstraint.OnCurve, index: Int): SketchRelation = when (val curve = curves[constraint.curve]) {
        is SketchCurve.Line -> line(constraint.curve, index).let { (a, b) -> SketchRelation.OnLine(point(constraint.point, index), a, b) }
        is SketchCurve.Spline ->
            onSpline(point(constraint.point, index), curve, index)
        else -> round(constraint.curve, index).let { (centre, radius) ->
            SketchRelation.OnCircle(point(constraint.point, index), centre, radius)
        }
    }

    /**
     * A curve held on the edge it uses: a line's ends at the edge's, a circle's centre and radius at its, an arc's centre
     * and ends at its; a point an earlier curve's edge already holds is not held twice. Where the edge's place is not
     * known, or not of the curve's kind, it is held where it was drawn.
     */
    private fun usesEdge(constraint: SketchConstraint.UsesEdge, index: Int): List<SketchRelation> {
        val place = used[index]
        val pin = { point: Int, at: Vec2? -> SketchRelation.Pinned(point, at ?: drawn[point]).takeIf { heldOnEdges.add(point) } }
        return when (val curve = curves[constraint.curve]) {
            is SketchCurve.Line -> line(curve.id, index).let { (a, b) ->
                val straight = place as? UsedPlace.Straight
                listOfNotNull(pin(a, straight?.start), pin(b, straight?.end))
            }
            is SketchCurve.Circle -> round(curve.id, index).let { (centre, radius) ->
                val round = (place as? UsedPlace.Round)?.takeIf { it.ends == null }
                listOfNotNull(pin(centre, round?.centre), SketchRelation.Radius(radius, round?.radius ?: curve.radius))
            }
            is SketchCurve.Arc -> {
                val round = (place as? UsedPlace.Round)?.takeIf { it.ends != null }
                listOfNotNull(
                    pin(point(curve.centre, index), round?.centre),
                    pin(point(curve.start, index), round?.ends?.first),
                    pin(point(curve.end, index), round?.ends?.second),
                    SketchRelation.Radius(round(curve.id, index).second, round?.radius ?: curve.radius),
                )
            }
            is SketchCurve.Spline -> if (curve.id in derived) {
                derivedEnds(curve, index, pin)
            } else {
                listOfNotNull(pin(point(curve.start, index), null), pin(point(curve.end, index), null))
            }
            is EquationCurve -> throw SketchSetupFailure(
                Problem(
                    "constraint #${index + 1} holds ${curve.id}, a curve a formula draws, to an edge: only a line, a circle, an arc or a spline can be",
                ),
            )
            null -> missing(constraint.curve, index)
        }
    }

    /** An offset, to the side its curve is drawn on from the curve it is offset from: a line's left or right, a circle's out or in. */
    private fun offset(constraint: SketchConstraint.Offset, index: Int): List<SketchRelation> {
        val distance = size(constraint.value, index)
        return when (val copy = curves[constraint.curve]) {
            is SketchCurve.Line -> {
                val (p, q) = line(constraint.curve, index)
                val (a, b) = line(constraint.from, index)
                // An end an arc joins round the corner it is copied from stands square off that corner, as it is made.
                val source = curves.getValue(constraint.from) as SketchCurve.Line
                val (copyLine, joints) = (copy as SketchCurve.Line) to sketch.curves.filterIsInstance<SketchCurve.Arc>()
                val square = listOf(copyLine.start to source.start, copyLine.end to source.end).filter { (end, corner) ->
                    joints.any { it.centre == corner && end in it.ends }
                }.map { (end, corner) -> SketchRelation.Square(point(end, index), point(corner, index), a, b) }
                listOf(SketchRelation.OffsetLine(p, q, a, b, distance, left = Predicates.orient2d(drawn[a], drawn[b], drawn[p]) >= 0)) +
                    square
            }
            // A spline's offset moves whole with what it is drawn off: its ends held where the offset's are.
            is SketchCurve.Spline -> derivedEnds(copy, index) { p, at -> SketchRelation.Pinned(p, at) }
            else -> {
                val outer = curves[constraint.curve]
                val inner = curves[constraint.from]
                val drawnRadius = { curve: SketchCurve? -> (curve as? SketchCurve.Round)?.radius ?: 0.0 }
                listOf(
                    SketchRelation.OffsetRadius(
                        round(constraint.curve, index).second,
                        round(constraint.from, index).second,
                        distance,
                        outward = drawnRadius(outer) >= drawnRadius(inner),
                    ),
                )
            }
        }
    }

    /** The relations of a constraint between curves, or a point and a curve: touching, concentric, or a gap. */
    private fun betweenCurves(constraint: SketchConstraint, index: Int): List<SketchRelation> = when (constraint) {
        is SketchConstraint.Tangent -> {
            val (a, b) = line(constraint.line, index)
            val (centre, radius) = round(constraint.curve, index)
            val end = constraint.at?.let { point(it, index) } ?: sharedArcEnd(constraint.curve, a, b)
            if (end != null && end != a && end != b) {
                throw SketchSetupFailure(Problem("constraint #${index + 1} touches at a point that does not end its line"))
            }
            val left = Predicates.orient2d(drawn[a], drawn[b], drawn[centre]) >= 0
            listOf(SketchRelation.Tangent(a, b, centre, radius, left, at = end))
        }
        is SketchConstraint.RoundsTouching -> listOf(roundGap(constraint.a, constraint.b, 0.0, index))
        is SketchConstraint.Concentric -> listOf(
            SketchRelation.Coincident(round(constraint.a, index).first, round(constraint.b, index).first),
        )
        is SketchConstraint.PointGap -> listOf(pointGap(constraint, index))
        is SketchConstraint.CurveGap -> listOf(curveGap(constraint, index))
        else -> emptyList()
    }

    private fun sharedArcEnd(curve: SketchCurveId, a: Int, b: Int): Int? {
        val arc = curves[curve] as? SketchCurve.Arc ?: return null
        if (curve in onEdges) return null
        return listOf(a, b).firstOrNull { pointIds[it] == arc.start || pointIds[it] == arc.end }
    }

    /** Rounds [a] and [b] [gap] apart where nearest: one inside the other where it was drawn so, else outside each other. */
    private fun roundGap(a: SketchCurveId, b: SketchCurveId, gap: Double, index: Int): SketchRelation {
        val (first, second) = round(a, index) to round(b, index)
        val (outer, inner) = if (drawnRadius(a) >= drawnRadius(b)) first to second else second to first
        // One inside the other where their centres lie nearer where [gap] inside would put them than where outside would:
        // touching inside, they lie exactly the difference of their radii apart, which a test against it reads either way.
        val apart = drawn[first.first].distanceTo(drawn[second.first])
        val inside = abs(apart - (abs(drawnRadius(a) - drawnRadius(b)) - gap)) < abs(apart - (drawnRadius(a) + drawnRadius(b) + gap))
        return if (inside) {
            // Held round one centre, they are read as one point, so only their radii differ.
            val centre = if (heldConcentric(a, b)) outer.first else inner.first
            SketchRelation.RoundGap(outer.first, outer.second, centre, inner.second, gap, inside = true)
        } else {
            SketchRelation.RoundGap(first.first, first.second, second.first, second.second, gap, inside = false)
        }
    }

    /** Whether rounds [a] and [b] are held round one centre: they share it, or a constraint holds them so. */
    private fun heldConcentric(a: SketchCurveId, b: SketchCurveId): Boolean {
        val (ca, cb) = curves[a]?.centre to curves[b]?.centre
        return ca == cb || sketch.constraints.any {
            (it is SketchConstraint.Concentric && setOf(it.a, it.b) == setOf(a, b)) ||
                (it is SketchConstraint.Coincident && setOf(it.a, it.b) == setOf(ca, cb))
        }
    }

    private fun drawnRadius(curve: SketchCurveId): Double = (curves[curve] as? SketchCurve.Round)?.radius ?: 0.0

    /** A point that far from a line, on its side as drawn, or from a round, outside or inside it as drawn. */
    private fun pointGap(constraint: SketchConstraint.PointGap, index: Int): SketchRelation {
        val point = point(constraint.point, index)
        val distance = size(constraint.value, index)
        return when (curves[constraint.curve]) {
            is SketchCurve.Line -> line(constraint.curve, index).let { (a, b) ->
                SketchRelation.OnSide(point, a, b, distance, left = Predicates.orient2d(drawn[a], drawn[b], drawn[point]) >= 0)
            }
            else -> round(constraint.curve, index).let { (centre, radius) ->
                val inside = drawn[point].distanceTo(drawn[centre]) < drawnRadius(constraint.curve)
                SketchRelation.RoundGap(centre, radius, point, null, distance, inside)
            }
        }
    }

    /** Two curves that far apart where nearest: lines parallel, a line clear of a round, or two rounds. */
    private fun curveGap(constraint: SketchConstraint.CurveGap, index: Int): SketchRelation {
        val distance = size(constraint.value, index)
        val (first, second) = curves[constraint.a] to curves[constraint.b]
        return when {
            first is SketchCurve.Line && second is SketchCurve.Line -> {
                val (a, b) = line(constraint.a, index)
                val (p, q) = line(constraint.b, index)
                SketchRelation.OffsetLine(p, q, a, b, distance, left = Predicates.orient2d(drawn[a], drawn[b], drawn[p]) >= 0)
            }
            first is SketchCurve.Line || second is SketchCurve.Line -> {
                val (lineId, roundId) = if (first is SketchCurve.Line) constraint.a to constraint.b else constraint.b to constraint.a
                val (a, b) = line(lineId, index)
                val (centre, radius) = round(roundId, index)
                SketchRelation.Tangent(
                    a,
                    b,
                    centre,
                    radius,
                    left = Predicates.orient2d(drawn[a], drawn[b], drawn[centre]) >= 0,
                    gap = distance,
                )
            }
            else -> roundGap(constraint.a, constraint.b, distance, index)
        }
    }

    private fun equal(constraint: SketchConstraint.Equal, index: Int): SketchRelation {
        val first = curves[constraint.a]
        val second = curves[constraint.b]
        return when {
            first is SketchCurve.Line && second is SketchCurve.Line -> {
                val (a, b) = line(constraint.a, index)
                val (c, d) = line(constraint.b, index)
                SketchRelation.EqualLength(a, b, c, d)
            }
            first !is SketchCurve.Line && second !is SketchCurve.Line ->
                SketchRelation.EqualRadius(round(constraint.a, index).second, round(constraint.b, index).second)
            else -> throw SketchSetupFailure(Problem("constraint #${index + 1} makes a line equal to a circle or an arc"))
        }
    }
}

internal class NamedRegions(val regions: Outcome<List<SketchRegion>>, val problems: List<Failure> = emptyList())

/**
 * The regions [sketch]'s curves bound once solved, with each one's name: corners are its points, those its
 * coincidences join counting as one, so the loops close where the constraints say, never where points merely happen to
 * lie close. A region is named by the corners round its outside, or by its circle, which last through edits that move
 * them.
 */
internal fun regionsOf(sketch: SketchDefinition, geometry: SketchGeometry, memory: RegionMemory?): NamedRegions {
    memory?.begin()
    val (points, radii) = geometry.points to geometry.radii
    val ids = points.keys.toList()
    // Joined in place, one joint at a time: a map copied for each would grow as the square of the joints.
    val joined = LinkedHashMap(ids.associateWith { it }).also { roots ->
        sketch.constraints.filterIsInstance<SketchConstraint.Coincident>().forEach { joint ->
            val (a, b) = rootOf(roots, joint.a) to rootOf(roots, joint.b)
            if (a != b) roots[b] = a
        }
    }
    val roots = ids.associateWith { rootOf(joined, it) }
    val corners = roots.values.distinct()
    val indices = corners.withIndex().associate { (index, corner) -> corner to index }
    val cornerOf = { id: SketchPointId -> indices.getValue(roots[id] ?: rootOf(joined, id)) }
    val places = corners.map(points::getValue)
    // A point held on a curve is a corner of it: the curve is drawn in pieces between the corners on it.
    val held = sketch.constraints.filterIsInstance<SketchConstraint.OnCurve>().groupBy({ it.curve }, { cornerOf(it.point) })
    // Construction curves guide the drawing and bound nothing, nor does a curve with a point off the plane: a region is
    // flat by what its curves are, never by free points happening to line up (decision 3).
    val free = sketch.points.filter { it.free }.mapTo(LinkedHashSet()) { it.id }
    val pieces = sketch.curves.filterNot { curve -> curve.construction || curve.points.any { it in free } }
        .map { curve -> Split(curve, held[curve.id].orEmpty().distinct(), cornerOf, geometry, places) }
    // A circle with one corner on it is split there and across from there, at a corner of its own.
    val across = pieces.mapNotNull { it.across }
    val all = places + across
    val owned = pieces.flatMap { piece -> piece.drawn(all, places.size + across.indexOf(piece.across)).map { it to piece.id } }
    // Each letter of a text that is not a note a region of its own, named by the text and its place in it (report 509).
    val letters = sketch.texts.filterNot { it.note }.flatMap { text ->
        geometry.texts[text.id]?.let { place -> textProfiles(text.text, place) }.orEmpty()
            .mapIndexed { index, profile -> SketchRegion("${text.id}$ORDINAL${index + 1}", profile, filled = true) }
    }
    if (sketch.curves.none { !it.construction } && letters.isNotEmpty()) return NamedRegions(Outcome.Done(letters))
    // Curves that cross cut each other there, as at a corner they share: each crossing a corner of its own. Each part of
    // the drawing apart from the rest is found alone, and kept in [memory] while it stays as it was.
    // A cached loop stays in sketch coordinates when its plane moves.
    val found = Regions.found(all, owned.map { it.first }, Frame.WORLD, memory)
    val crossings = found.cut.crossings.map { (i, j) -> owned[i].second to owned[j].second }
    val namedRegions = when (val regions = found.regions) {
        is Outcome.Done -> {
            val used = pieces.flatMapTo(LinkedHashSet()) { it.corners }
            val named = corners.mapIndexed { index, corner -> corner.takeIf { index in used } }
            val naming = RegionNames(sketch, SketchGeometry(points, radii), named, all.size, found.cut.corners, crossings)
            Outcome.Done(naming.named(regions.value) + letters)
        }
        is Outcome.Failed -> regions
    }
    return NamedRegions(namedRegions, found.problems)
}

/**
 * How a sketch's regions are named, as [geometry] has them, from [corners], the points that are corners, null for one no
 * curve ends at or is cut at: the first of [places], the corners the regions run through. After the first [drawn] of
 * those come corners where curves cross, the curves of each in [crossings]. A region runs through corners, which name it; a whole circle is named by the circle.
 */
private class RegionNames(
    private val sketch: SketchDefinition,
    geometry: SketchGeometry,
    private val corners: List<SketchPointId?>,
    private val drawn: Int,
    private val places: List<Vec2>,
    crossings: List<Pair<SketchCurveId, SketchCurveId>>,
) {
    private val points = geometry.points
    private val radii = geometry.radii

    // A crossing is named by the curves that cross there, and which of their crossings it is.
    private val crossingNames = LinkedHashMap<String, Int>().let { before ->
        crossings.map { (a, b) -> listOf(a.value, b.value).sorted().joinToString(CROSSING) }
            .map { pair -> pair + ORDINAL + (before[pair] ?: 0).also { before[pair] = it + 1 } }
    }

    private fun cornerName(index: Int): String? = when {
        index < corners.size -> corners[index]?.value
        index - drawn in crossingNames.indices -> crossingNames[index - drawn]
        else -> null
    }

    // Each place by the first of its indices, and each circle by its centre and radius: found at once, not by a search. A
    // point no curve runs through names no corner, though it lies at one: the origin, under a corner drawn there and not
    // joined to it, would name the region anew once the corner is dragged away.
    private val placeIndex: Map<Vec2, Int> by lazy {
        LinkedHashMap<Vec2, Int>(places.size * 2).also { found ->
            places.forEachIndexed { index, at -> if (index >= corners.size || corners[index] != null) found.getOrPut(at) { index } }
        }
    }
    private val circles: Map<Pair<Vec2?, Double?>, SketchCurveId> by lazy {
        LinkedHashMap<Pair<Vec2?, Double?>, SketchCurveId>().also { found ->
            sketch.curves.filterIsInstance<SketchCurve.Circle>().forEach { found.getOrPut(points[it.centre] to radii[it.id]) { it.id } }
        }
    }

    private fun nameOf(region: Profile): String = when (val outer = region.outer) {
        is ProfileLoop.Path -> (listOf(outer.start) + outer.segments.map { it.end }).mapNotNull { at ->
            placeIndex[at]?.let(::cornerName)
        }.distinct().sorted().joinToString(CORNERS)
        is ProfileLoop.Round -> circles[outer.centre to outer.radius]?.value.orEmpty()
    }

    /**
     * The arcs round [region] and which way each runs: regions through the same corners, as the lens and the crescents
     * of two crossing circles, are told apart by them.
     */
    private fun arcsOf(region: Profile): String = (region.outer as? ProfileLoop.Path)?.let { path ->
        (listOf(path.start) + path.segments.map { it.end }).zipWithNext().zip(path.segments).mapNotNull { (ends, segment) ->
            (segment as? Segment.ArcTo)?.let { arc -> arcName(arc, ends.first.distanceTo(arc.centre)) }
        }.sorted().joinToString(ARCS)
    }.orEmpty()

    private fun arcName(arc: Segment.ArcTo, radius: Double): String? = sketch.curves.firstOrNull { curve ->
        curve.centre?.let(points::get) == arc.centre &&
            radii[curve.id]?.let { abs(it - radius) <= radius * SAME_RADIUS } == true
    }?.let { it.id.value + if (arc.counterclockwise) "+" else "-" }

    /**
     * The lines round [region] and which way each runs: the two parts of a circle a line cuts have the same corners and
     * run the same way round the circle, and are told apart by the line.
     */
    private fun linesOf(region: Profile): String = (region.outer as? ProfileLoop.Path)?.let { path ->
        (listOf(path.start) + path.segments.map { it.end }).zipWithNext().zip(path.segments).mapNotNull { (ends, segment) ->
            (segment as? Segment.LineTo)?.let { lineName(ends.first, ends.second) }
        }.sorted().joinToString(ARCS)
    }.orEmpty()

    private fun lineName(from: Vec2, to: Vec2): String? = sketch.curves.filterIsInstance<SketchCurve.Line>().firstNotNullOfOrNull { line ->
        val (a, b) = (points[line.start] ?: return@firstNotNullOfOrNull null) to (points[line.end] ?: return@firstNotNullOfOrNull null)
        val near = a.distanceTo(b) * SAME_RADIUS
        val on = listOf(from, to).all { abs(a.distanceTo(it) + it.distanceTo(b) - a.distanceTo(b)) <= near }
        if (on) line.id.value + (if (((b - a) dot (to - from)) > 0) "+" else "-") else null
    }

    /**
     * [regions] each with its name; one no other region shares stays as it was, those that share tell their arcs, and
     * those that share still their lines.
     */
    fun named(regions: List<Region>): List<SketchRegion> {
        val corners = regions.map { nameOf(it.profile) }
        val arcs = corners.toldApart { ARCS + arcsOf(regions[it].profile) }
        return arcs.toldApart { ARCS + linesOf(regions[it].profile) }
            .zip(regions) { name, region -> SketchRegion(name, region.profile, region.filled) }
    }

    /** These names, those that several share each with what [more] says of its place in the list. */
    private fun List<String>.toldApart(more: (Int) -> String): List<String> {
        val shared = groupingBy { it }.eachCount()
        return mapIndexed { index, name -> if (shared.getValue(name) > 1) name + more(index) else name }
    }
}

/**
 * [curve] as it is drawn for its regions, cut at [on], the corners held on it ([cornerOf] gives a point's): a line
 * between its ends and those corners in order along it, an arc from its start round through them to its end, and a
 * circle round through them, or with no corner on it whole.
 */
private class Split(
    private val curve: SketchCurve,
    on: List<Int>,
    private val cornerOf: (SketchPointId) -> Int,
    private val geometry: SketchGeometry,
    places: List<Vec2>,
) {
    private val points = geometry.points

    /** The curve's id, which the pieces it is drawn in come from. */
    val id: SketchCurveId get() = curve.id

    private val ends = curve.ends.map(cornerOf).toSet()
    private val inside = on.filterNot { it in ends }

    /** The corners it is drawn between. */
    val corners: Set<Int> get() = ends + inside
    private val radius = geometry.radii[curve.id]

    /** Where a circle with one corner on it is cut a second time: across from that corner. */
    val across: Vec2? = (curve as? SketchCurve.Circle)?.takeIf { inside.size == 1 }?.let { circle ->
        val centre = points.getValue(circle.centre)
        centre + (centre - places[inside.single()])
    }

    /** The pieces, among [places], the corners where [acrossAt] is the second cut of a circle with one corner. */
    fun drawn(places: List<Vec2>, acrossAt: Int): List<Drawn> = when (curve) {
        is SketchCurve.Line -> {
            val (from, to) = cornerOf(curve.start) to cornerOf(curve.end)
            val way = places[to] - places[from]
            val along = inside.sortedBy { (places[it] - places[from]) dot way }
            (listOf(from) + along + to).zipWithNext { a, b -> Drawn.Line(a, b) }
        }
        is SketchCurve.Arc -> {
            val centre = points.getValue(curve.centre)
            val (from, to) = cornerOf(curve.start) to cornerOf(curve.end)
            val round = inside.sortedBy { turnFrom(places[from], places[it], centre) }
            (listOf(from) + round + to).zipWithNext { a, b -> Drawn.Arc(a, b, centre) }
        }
        is SketchCurve.Circle -> {
            val centre = points.getValue(curve.centre)
            val cuts = if (inside.size == 1) inside + acrossAt else inside
            if (cuts.isEmpty()) {
                listOf(Drawn.Circle(centre, checkNotNull(radius)))
            } else {
                val round = cuts.sortedBy { turnFrom(places[cuts.first()], places[it], centre) }
                (round + round.first()).zipWithNext { a, b -> Drawn.Arc(a, b, centre) }
            }
        }
        // Along its spline, its ends exactly at its corners; the kernel cuts it where a corner held on it lies.
        is EquationCurve, is SketchCurve.Spline -> {
            val (from, to) = curve.ends.let { (start, end) -> cornerOf(start) to cornerOf(end) }
            val spline = geometry.splines.getValue(curve.id)
            val points = spline.points.toMutableList().apply {
                this[0] = places[from].let { Vec3(it.x, it.y, 0.0) }
                this[lastIndex] = places[to].let { Vec3(it.x, it.y, 0.0) }
            }
            listOf(Drawn.Curve(from, to, spline.copy(points = points)))
        }
    }
}

/** How far round counterclockwise from [start] [point] is, about [centre], from none up to a whole turn. */
private fun turnFrom(start: Vec2, point: Vec2, centre: Vec2): Double {
    val turn = atan2(point.y - centre.y, point.x - centre.x) - atan2(start.y - centre.y, start.x - centre.x)
    return (turn + 2 * PI) % (2 * PI)
}

// What joins the corners in a region's name; what joins the two curves in a crossing's, and its ordinal.
private const val CORNERS = "+"
private const val CROSSING = "x"
private const val ORDINAL = "#"
internal const val ARCS = "~"

// Two radii this close, as a share of them, are one circle's.
private const val SAME_RADIUS = 1e-9

private tailrec fun rootOf(roots: Map<SketchPointId, SketchPointId>, id: SketchPointId): SketchPointId {
    val up = roots[id] ?: return id
    return if (up == id) id else rootOf(roots, up)
}

private val AXES = listOf("x", "y", "z")
