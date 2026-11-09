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
import dittocad.kernel.construct.Drawn
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Regions
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.exact.Predicates
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import kotlin.math.PI
import kotlin.math.atan2

/** Where a solved sketch's points and the radii of its circles and arcs are, in its plane. */
class SketchGeometry(val points: Map<SketchPointId, Vec2>, val radii: Map<SketchCurveId, Double>)

/** How far a solved sketch is from fully defined: the ways it can still move, and the points and curves that can. */
class SketchFreedom(val count: Int, val points: Set<SketchPointId>, val curves: Set<SketchCurveId>)

/** A region a sketch's curves bound, by its [name]: its corners' ids round its outside, or its circle's id. */
class SketchRegion(val name: String, val profile: Profile)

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
) {
    /** What is wrong with the sketch as a whole: constraints that cannot all hold. */
    val problem: Problem? get() = conflicting.takeIf { it.isNotEmpty() }?.let { constraints ->
        Problem(
            "constraints ${constraints.sorted().joinToString {
                "#${it + 1}"
            }} cannot all hold",
            remedy = "remove one of them, or change a size",
        )
    }
}

/** The problem a solved sketch has wherever it is placed: constraints that cannot all hold. */
fun conflict(solve: SketchSolve): Problem? = solve.conflicting.takeIf { it.isNotEmpty() }?.let { constraints ->
    Problem(
        "constraints ${constraints.sorted().joinToString {
            "#${it + 1}"
        }} cannot all hold",
        remedy = "remove one of them, or change a size",
    )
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
) {
    fun on(frame: Frame): SolvedSketch =
        SolvedSketch(frame, geometry, freedom, redundant, conflicting, regionsOf(sketch, geometry.points, geometry.radii, frame))
}

/** The plane a sketch on a plane is drawn in, its origin evaluated with [parameters]; null for a sketch on a face. */
fun planeOf(sketch: SketchDefinition, parameters: Map<String, Quantity>): Frame? {
    if (sketch.face != null || sketch.on != null) return null
    val origin = sketch.origin.mapIndexed { axis, expression -> length(expression, "origin ${AXES[axis]}", parameters) }
    return frameOn(sketch.plane, Vec3(origin[0], origin[1], origin[2]))
}

/**
 * Solves [sketch] with [parameters]' values: every size evaluated from its expression, every point solved from where it
 * is. Throws [SketchSetupFailure] when a size or a reference cannot be set up.
 */
fun solveSketch(sketch: SketchDefinition, parameters: Map<String, Quantity>): SketchSolve {
    val setup = Setup(sketch, parameters)
    val solution = SketchSolver().solve(setup.system())
    val points = (listOf(SketchPointId.ORIGIN) + sketch.points.map { it.id }).zip(solution.points).toMap()
    val radii = setup.circular.keys.associateWith { solution.radii[setup.circular.getValue(it)] }
    val ownerOf = { relation: Int -> setup.owners[relation] }
    val geometry = SketchGeometry(points, radii)
    return when (solution) {
        is SketchSolution.Solved -> SketchSolve(
            sketch,
            geometry,
            SketchFreedom(
                solution.freedom,
                solution.freePoints.map { setup.pointIds[it] }.filterNot { it == SketchPointId.ORIGIN }.toSet(),
                setup.circular.filterValues { it in solution.freeRadii }.keys,
            ),
            solution.redundant.mapNotNull(ownerOf).toSet(),
            emptySet(),
        )
        is SketchSolution.Conflict -> SketchSolve(
            sketch,
            geometry,
            SketchFreedom(0, emptySet(), emptySet()),
            emptySet(),
            solution.conflicting.mapNotNull(ownerOf).toSet(),
        )
        is SketchSolution.Unsettled -> throw SketchSetupFailure(
            Problem(
                "solving the sketch did not settle within the ${solution.steps} steps its points allow",
                remedy = "draw its points nearer where its constraints put them, or remove a constraint",
            ),
        )
    }
}

/** The names [sketch]'s sizes and origin read. */
fun namesIn(sketch: SketchDefinition): Set<String> =
    ((if (sketch.face == null && sketch.on == null) sketch.origin else emptyList()) + sketch.constraints.mapNotNull(::valueOf))
        .flatMap(::namesIn)
        .toSet()

private fun valueOf(constraint: SketchConstraint): String? = when (constraint) {
    is SketchConstraint.Distance -> constraint.value
    is SketchConstraint.HorizontalDistance -> constraint.value
    is SketchConstraint.VerticalDistance -> constraint.value
    is SketchConstraint.Radius -> constraint.value
    is SketchConstraint.Angle -> constraint.value
    is SketchConstraint.Offset -> constraint.value
    else -> null
}

private fun namesIn(expression: String): Set<String> = parseMaths(expression).valueOrNull()?.readNames().orEmpty()

private fun length(expression: String, what: String, parameters: Map<String, Quantity>): Double =
    measure(expression, what, parameters, Dimension.LENGTH)

/** [expression]'s value with [parameters], in radians, for [what]; a setup failure where it is not an angle. */
private fun angle(expression: String, what: String, parameters: Map<String, Quantity>): Double =
    measure(expression, what, parameters, Dimension.ANGLE)

private fun measure(expression: String, what: String, parameters: Map<String, Quantity>, dimension: Dimension): Double =
    when (val value = evaluateExpression(expression, parameters)) {
        is Checked.Rejected -> throw SketchSetupFailure(Problem("$what '$expression': ${value.diagnostics.first().message}"))
        is Checked.Accepted -> value.value.takeIf { it.dimension == dimension }?.value
            ?.also { if (!it.isFinite()) throw SketchSetupFailure(Problem(notFinite(what, expression), remedy = NOT_FINITE_REMEDY)) }
            ?: throw SketchSetupFailure(Problem("$what '$expression' is ${value.value.dimension}, not $dimension"))
    }

/** A sketch turned into the solver's terms: points and radii by index, and each relation with the constraint it came from. */
private class Setup(private val sketch: SketchDefinition, private val parameters: Map<String, Quantity>) {
    val pointIds: List<SketchPointId> = listOf(SketchPointId.ORIGIN) + sketch.points.map { it.id }

    /** Where the points are drawn, the origin first: where solving starts, and what a tangent's side is read from. */
    private val drawn: List<Vec2> = listOf(Vec2(0.0, 0.0)) + sketch.points.map { Vec2(it.x, it.y) }
    private val pointIndex = pointIds.withIndex().associate { (index, id) -> id to index }
    private val curves = sketch.curves.associateBy { it.id }

    /** The circles and arcs, by the index of their radius. */
    val circular: Map<SketchCurveId, Int> = sketch.curves.filter { it !is SketchCurve.Line }.withIndex().associate { (index, curve) ->
        curve.id to
            index
    }

    private val built: List<Pair<SketchRelation, Int?>> = arcEnds() + sketch.constraints.flatMapIndexed { index, constraint ->
        relationsOf(constraint, index).map { it to index }
    }

    /** The constraint each relation came from, by relation index: null for an arc's own. */
    val owners: List<Int?> = built.map { it.second }

    fun system() = SketchSystem(
        drawn,
        sketch.curves.filter { it !is SketchCurve.Line }.map { curve ->
            when (curve) {
                is SketchCurve.Circle -> curve.radius
                is SketchCurve.Arc -> curve.radius
                is SketchCurve.Line -> error("a line has no radius")
            }
        },
        setOf(0),
        built.map { it.first },
    )

    /** Each arc keeps both its ends on its circle. */
    private fun arcEnds(): List<Pair<SketchRelation, Int?>> = sketch.curves.filterIsInstance<SketchCurve.Arc>().flatMap { arc ->
        val radius = circular.getValue(arc.id)
        listOf(
            SketchRelation.OnCircle(point(arc.start, null), point(arc.centre, null), radius) to null,
            SketchRelation.OnCircle(point(arc.end, null), point(arc.centre, null), radius) to null,
        )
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
        is SketchCurve.Circle -> point(curve.centre, constraint) to circular.getValue(id)
        is SketchCurve.Arc -> point(curve.centre, constraint) to circular.getValue(id)
        is SketchCurve.Line -> throw SketchSetupFailure(Problem("constraint #${constraint + 1} wants $id to be a circle or an arc"))
        null -> missing(id, constraint)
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
        is SketchConstraint.Offset -> listOf(offset(constraint, index))
        is SketchConstraint.Symmetric -> line(constraint.line, index).let { (a, b) ->
            listOf(SketchRelation.Symmetric(point(constraint.a, index), point(constraint.b, index), a, b))
        }
        is SketchConstraint.Collinear -> {
            val (a, b) = line(constraint.a, index)
            val (c, d) = line(constraint.b, index)
            listOf(SketchRelation.OnLine(c, a, b), SketchRelation.OnLine(d, a, b))
        }
        is SketchConstraint.Perpendicular -> {
            val (a, b) = line(constraint.a, index)
            val (c, d) = line(constraint.b, index)
            listOf(SketchRelation.Perpendicular(a, b, c, d))
        }
        is SketchConstraint.Equal -> listOf(equal(constraint, index))
        is SketchConstraint.OnCurve -> listOf(
            when (curves[constraint.curve]) {
                is SketchCurve.Line -> line(constraint.curve, index).let { (a, b) ->
                    SketchRelation.OnLine(point(constraint.point, index), a, b)
                }
                else -> round(constraint.curve, index).let { (centre, radius) ->
                    SketchRelation.OnCircle(point(constraint.point, index), centre, radius)
                }
            },
        )
        is SketchConstraint.Tangent -> {
            val (a, b) = line(constraint.line, index)
            val (centre, radius) = round(constraint.curve, index)
            listOf(SketchRelation.Tangent(a, b, centre, radius, left = Predicates.orient2d(drawn[a], drawn[b], drawn[centre]) >= 0))
        }
        is SketchConstraint.Fixed -> point(constraint.point, index).let { listOf(SketchRelation.Pinned(it, drawn[it])) }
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
    }

    /** An offset, to the side its curve is drawn on from the curve it is offset from: a line's left or right, a circle's out or in. */
    private fun offset(constraint: SketchConstraint.Offset, index: Int): SketchRelation {
        val distance = size(constraint.value, index)
        return when (curves[constraint.curve]) {
            is SketchCurve.Line -> {
                val (p, q) = line(constraint.curve, index)
                val (a, b) = line(constraint.from, index)
                SketchRelation.OffsetLine(p, q, a, b, distance, left = Predicates.orient2d(drawn[a], drawn[b], drawn[p]) >= 0)
            }
            else -> {
                val outer = curves[constraint.curve]
                val inner = curves[constraint.from]
                val drawnRadius = { curve: SketchCurve? ->
                    (curve as? SketchCurve.Circle)?.radius ?: (curve as? SketchCurve.Arc)?.radius
                        ?: 0.0
                }
                SketchRelation.OffsetRadius(
                    round(constraint.curve, index).second,
                    round(constraint.from, index).second,
                    distance,
                    outward = drawnRadius(outer) >= drawnRadius(inner),
                )
            }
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

/**
 * The regions [sketch]'s curves bound once solved, with each one's name: corners are its points, those its
 * coincidences join counting as one, so the loops close where the constraints say, never where points merely happen to
 * lie close. A region is named by the corners round its outside, or by its circle, which last through edits that move
 * them.
 */
private fun regionsOf(
    sketch: SketchDefinition,
    points: Map<SketchPointId, Vec2>,
    radii: Map<SketchCurveId, Double>,
    frame: Frame,
): Outcome<List<SketchRegion>> {
    val ids = points.keys.toList()
    val joined = sketch.constraints.filterIsInstance<SketchConstraint.Coincident>()
        .fold(ids.associateWith { it }) { roots, joint ->
            val (a, b) = rootOf(roots, joint.a) to rootOf(roots, joint.b)
            if (a == b) roots else roots + (b to a)
        }
    val corners = ids.map { rootOf(joined, it) }.distinct()
    val cornerOf = { id: SketchPointId -> corners.indexOf(rootOf(joined, id)) }
    val places = corners.map(points::getValue)
    // A point held on a curve is a corner of it: the curve is drawn in pieces between the corners on it.
    val held = sketch.constraints.filterIsInstance<SketchConstraint.OnCurve>().groupBy({ it.curve }, { cornerOf(it.point) })
    val pieces = sketch.curves.map { curve -> Split(curve, held[curve.id].orEmpty().distinct(), cornerOf, points, radii, places) }
    // A circle with one corner on it is split there and across from there, at a corner of its own.
    val across = pieces.mapNotNull { it.across }
    val all = places + across
    val drawn = pieces.flatMap { it.drawn(all, places.size + across.indexOf(it.across)) }
    val circles = sketch.curves.filterIsInstance<SketchCurve.Circle>()
    fun nameOf(region: Profile): String = when (val outer = region.outer) {
        is ProfileLoop.Path -> (listOf(outer.start) + outer.segments.map { it.end }).mapNotNull { at ->
            places.indexOf(at).takeIf { it >= 0 }?.let { corners[it].value }
        }.distinct().sorted().joinToString(CORNERS)
        is ProfileLoop.Round -> circles.firstOrNull {
            points[it.centre] == outer.centre && radii[it.id] == outer.radius
        }?.id?.value.orEmpty()
    }
    return when (val regions = Regions.of(all, drawn, frame)) {
        is Outcome.Done -> Outcome.Done(regions.value.map { SketchRegion(nameOf(it), it) })
        is Outcome.Failed -> regions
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
    private val points: Map<SketchPointId, Vec2>,
    radii: Map<SketchCurveId, Double>,
    places: List<Vec2>,
) {
    private val ends = when (curve) {
        is SketchCurve.Line -> setOf(cornerOf(curve.start), cornerOf(curve.end))
        is SketchCurve.Arc -> setOf(cornerOf(curve.start), cornerOf(curve.end))
        is SketchCurve.Circle -> emptySet()
    }
    private val inside = on.filterNot { it in ends }
    private val radius = radii[curve.id]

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
    }
}

/** How far round counterclockwise from [start] [point] is, about [centre], from none up to a whole turn. */
private fun turnFrom(start: Vec2, point: Vec2, centre: Vec2): Double {
    val turn = atan2(point.y - centre.y, point.x - centre.x) - atan2(start.y - centre.y, start.x - centre.x)
    return (turn + 2 * PI) % (2 * PI)
}

// What joins the corners in a region's name.
private const val CORNERS = "+"

private tailrec fun rootOf(roots: Map<SketchPointId, SketchPointId>, id: SketchPointId): SketchPointId {
    val up = roots[id] ?: return id
    return if (up == id) id else rootOf(roots, up)
}

private val AXES = listOf("x", "y", "z")
