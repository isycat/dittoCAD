package dittocad.constraints

import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * A relation between the points of a sketch drawn in space, not on a plane, by the points' indices: among themselves,
 * or to what the model gives, a face's plane, a straight edge's or an axis's line, a round face's cylinder or sphere,
 * carried as their places so the system needs nothing of the model.
 */
sealed interface SpaceRelation {
    /** Points [a] and [b] at one place. */
    data class Coincident(val a: Int, val b: Int) : SpaceRelation

    /** Points [a] and [b] [distance] apart. */
    data class Distance(val a: Int, val b: Int, val distance: Double) : SpaceRelation

    /** The line from [a] to [b] along [direction]: one of the model's axes, an edge's or a face's normal. */
    data class Along(val a: Int, val b: Int, val direction: Vec3) : SpaceRelation

    /** The lines [a] to [b] and [c] to [d] parallel. */
    data class Parallel(val a: Int, val b: Int, val c: Int, val d: Int) : SpaceRelation

    /** The lines [a] to [b] and [c] to [d] square to each other. */
    data class Perpendicular(val a: Int, val b: Int, val c: Int, val d: Int) : SpaceRelation

    /** The lines [a] to [b] and [c] to [d] at [angle], in radians, between their directions. */
    data class Angle(val a: Int, val b: Int, val c: Int, val d: Int, val angle: Double) : SpaceRelation

    /** [point] [distance] from the plane through [origin] square to the unit [normal], on its side; 0 on it: a flat face. */
    data class OnPlane(val point: Int, val origin: Vec3, val normal: Vec3, val distance: Double = 0.0) : SpaceRelation

    /** The line from [a] to [b] parallel to the plane square to the unit [normal]: along a flat face. */
    data class ParallelToPlane(val a: Int, val b: Int, val normal: Vec3) : SpaceRelation

    /** [point] on the line through [origin] along the unit [direction]: a straight edge, an axis. */
    data class OnLine(val point: Int, val origin: Vec3, val direction: Vec3) : SpaceRelation

    /** [point] on the cylinder of [radius] about the line through [origin] along the unit [axis]: a round face. */
    data class OnCylinder(val point: Int, val origin: Vec3, val axis: Vec3, val radius: Double) : SpaceRelation

    /** [point] on the sphere of [radius] about [centre]: a sphere's face. */
    data class OnSphere(val point: Int, val centre: Vec3, val radius: Double) : SpaceRelation

    /**
     * [point] on the cone about the line through [origin] along the unit [axis], [radius] across there and widening by
     * [slope] for each unit along the axis: a conical face.
     */
    data class OnCone(val point: Int, val origin: Vec3, val axis: Vec3, val radius: Double, val slope: Double) : SpaceRelation

    /** [point] on the ring of tube [minor] round the circle of [major] about [centre] square to the unit [axis]: a torus. */
    data class OnTorus(val point: Int, val centre: Vec3, val axis: Vec3, val major: Double, val minor: Double) : SpaceRelation

    /** [point] held at [at]: a vertex of the model, or a point fixed where it is. */
    data class Pinned(val point: Int, val at: Vec3) : SpaceRelation
}

/** A sketch in space: its points where they were drawn, those that stay where they are, and the relations among them. */
class SpaceSystem(val points: List<Vec3>, val fixed: Set<Int>, val relations: List<SpaceRelation>)

/** What solving a sketch in space found: where every point ended up, and how the relations hold there. */
sealed interface SpaceSolution {
    val points: List<Vec3>

    /**
     * Every relation holds. [freedom] counts the ways the sketch can still move, [freePoints] are the points that can,
     * and [redundant] lists, by index, relations the others already imply.
     */
    data class Solved(override val points: List<Vec3>, val freedom: Int, val freePoints: Set<Int>, val redundant: List<Int>) :
        SpaceSolution

    /** No sketch satisfies the relations; [conflicting] is a smallest set of them, by index, that cannot hold together. */
    data class Conflict(override val points: List<Vec3>, val conflicting: List<Int>) : SpaceSolution

    /**
     * A piece of it, solving, stopped after the steps its unknowns allow, neither holding nor settled: its points stay
     * where they were drawn, the other pieces' are solved, and [unsettled] lists, by index, the relations of those that did not settle.
     */
    data class Unsettled(override val points: List<Vec3>, val unsettled: List<Int> = emptyList()) : SpaceSolution
}

/**
 * Solves sketches in space by Levenberg–Marquardt from where their points are, as [SketchSolver] solves those on a
 * plane: the solution found is the one nearest what was drawn, each relation gives its equations' derivatives exactly,
 * and the rank of their Jacobian at the solution gives the freedom left, what can still move and what is redundant.
 */
class SpaceSketchSolver(private val tolerance: Double = 1e-9, private val stepsPerUnknown: Int = STEPS_PER_UNKNOWN) {
    /**
     * [system] solved piece by piece: relations that share no point that moves are solved apart, so one piece that does
     * not settle or cannot hold leaves the others solved.
     */
    fun solve(system: SpaceSystem): SpaceSolution {
        val pieces = piecesOf(system)
        if (pieces.size <= 1) return solveWhole(system)
        val solved = pieces.map { piece -> SolvedPiece(system, piece, solveWhole(piece.alone(system))) }
        val points = system.points.indices.map { at ->
            solved.firstOrNull { at in it.moves }?.solution?.points?.get(at) ?: system.points[at]
        }
        val conflicting = solved.flatMap { it.conflicting }.sorted()
        val unsettled = solved.filter { it.solution is SpaceSolution.Unsettled }.flatMap { it.piece.relations }.sorted()
        val loose = system.points.indices - system.fixed - pieces.flatMapTo(HashSet()) { it.points }
        return when {
            conflicting.isNotEmpty() -> SpaceSolution.Conflict(points, conflicting)
            unsettled.isNotEmpty() -> SpaceSolution.Unsettled(points, unsettled)
            else -> solved.map { it.solution as SpaceSolution.Solved }.let { whole ->
                SpaceSolution.Solved(
                    points,
                    freedom = whole.sumOf { it.freedom } + AXES * loose.size,
                    freePoints = whole.flatMapTo(HashSet()) { it.freePoints } + loose,
                    redundant = solved.flatMap { it.redundant }.sorted(),
                )
            }
        }
    }

    /** A piece of a system solved alone: where its points went, unless it did not settle, and its relations by their indices in the whole. */
    private class SolvedPiece(system: SpaceSystem, val piece: SpacePiece, val solution: SpaceSolution) {
        val moves: Set<Int> = if (solution is SpaceSolution.Unsettled) emptySet() else piece.points - system.fixed
        val conflicting: List<Int> = (solution as? SpaceSolution.Conflict)?.conflicting.orEmpty().map(piece.relations::get)
        val redundant: List<Int> = (solution as? SpaceSolution.Solved)?.redundant.orEmpty().map(piece.relations::get)
    }

    private fun solveWhole(system: SpaceSystem): SpaceSolution {
        val unknowns = SpaceUnknowns(system)
        val limit = stepsPerUnknown * (unknowns.count + 1)
        val all = system.relations.indices.toList()
        val relaxed = relax(system, unknowns, all, limit)
        val points = unknowns.points(relaxed.values)
        if (!relaxed.settled) return SpaceSolution.Unsettled(system.points, all)
        if (relaxed.residual > tolerance) {
            return conflictingSet(system, unknowns, limit)?.let { SpaceSolution.Conflict(points, it) }
                ?: SpaceSolution.Unsettled(system.points, all)
        }
        val jacobian = jacobian(system, unknowns, relaxed.values, all)
        val independent = independentRows(jacobian).toSet()
        val firstRows = system.relations.runningFold(0) { row, relation -> row + spaceTerms(relation, relaxed.values).size }
        val redundant = all.filter { index -> (firstRows[index] until firstRows[index + 1]).none { it in independent } }
        val moving = nullSpace(jacobian).flatMap { direction -> direction.indices.filter { abs(direction[it]) > FREE } }
        return SpaceSolution.Solved(
            points,
            freedom = jacobian.columns - independent.size,
            freePoints = moving.map { unknowns.coordinateOf(it) / AXES }.toSet(),
            redundant = redundant,
        )
    }

    private class Relaxed(val values: DoubleArray, val residual: Double, val settled: Boolean)

    private fun relax(system: SpaceSystem, unknowns: SpaceUnknowns, active: List<Int>, limit: Int): Relaxed {
        var values = unknowns.start()
        var residuals = residuals(system, values, active)
        var damping = INITIAL_DAMPING
        var settled = false
        var steps = 0
        while (!settled && steps++ < limit) {
            val holds = norm(residuals) <= tolerance
            val step = if (holds) null else dampedStep(jacobian(system, unknowns, values, active), residuals, damping)
            if (step == null || norm(step) < STEP_FLOOR) {
                settled = true
                continue
            }
            val trial = unknowns.moved(values, step)
            val tried = residuals(system, trial, active)
            if (norm(tried) < norm(residuals)) {
                values = trial
                residuals = tried
                damping = maxOf(damping / DAMPING_DOWN, MIN_DAMPING)
            } else {
                damping *= DAMPING_UP
                // Damped past any step at all: no step brings the relations closer, so it has settled where it is.
                settled = damping > MAX_DAMPING
            }
        }
        return Relaxed(values, norm(residuals), settled || norm(residuals) <= tolerance)
    }

    private fun residuals(system: SpaceSystem, values: DoubleArray, active: List<Int>): DoubleArray =
        active.flatMap { spaceTerms(system.relations[it], values) }.map { it.value }.toDoubleArray()

    private fun jacobian(system: SpaceSystem, unknowns: SpaceUnknowns, values: DoubleArray, active: List<Int>): Matrix {
        val terms = active.flatMap { spaceTerms(system.relations[it], values) }
        val matrix = Matrix(terms.size, unknowns.count)
        terms.forEachIndexed { row, term ->
            term.partials.forEach { (coordinate, derivative) ->
                unknowns.column(coordinate)?.let { matrix[row, it] = matrix[row, it] + derivative }
            }
        }
        return matrix
    }

    /** A smallest set of relations that cannot all hold, each dropped in turn and kept only if dropping it resolves it. */
    private fun conflictingSet(system: SpaceSystem, unknowns: SpaceUnknowns, limit: Int): List<Int>? =
        system.relations.indices.fold<Int, List<Int>?>(system.relations.indices.toList()) { kept, index ->
            kept?.let {
                val without = kept - index
                val relaxed = relax(system, unknowns, without, limit)
                when {
                    !relaxed.settled -> null
                    relaxed.residual > tolerance -> without
                    else -> kept
                }
            }
        }

    private companion object {
        const val STEPS_PER_UNKNOWN = 25
        const val INITIAL_DAMPING = 1e-3
        const val MIN_DAMPING = 1e-12
        const val MAX_DAMPING = 1e12
        const val DAMPING_DOWN = 3.0
        const val DAMPING_UP = 4.0
        const val STEP_FLOOR = 1e-15
        const val FREE = 1e-6
    }
}

/** The points' coordinates, x, y and z of each in turn, and which are unknowns: all but those of the fixed points. */
private class SpaceUnknowns(private val system: SpaceSystem) {
    private val coordinates = AXES * system.points.size
    private val free = (0 until coordinates).filter { it / AXES !in system.fixed }
    private val columns = free.withIndex().associate { (column, coordinate) -> coordinate to column }
    val count = free.size

    fun column(coordinate: Int): Int? = columns[coordinate]

    fun coordinateOf(column: Int): Int = free[column]

    fun start(): DoubleArray = DoubleArray(coordinates) { system.points[it / AXES].component(it % AXES) }

    fun moved(values: DoubleArray, step: DoubleArray): DoubleArray =
        values.copyOf().also { moved -> free.forEachIndexed { column, coordinate -> moved[coordinate] += step[column] } }

    fun points(values: DoubleArray): List<Vec3> = system.points.indices.map { pointOf(values, it) }
}

private fun Vec3.component(axis: Int) = when (axis) {
    0 -> x
    1 -> y
    else -> z
}

private fun pointOf(values: DoubleArray, point: Int) = (AXES * point).let { Vec3(values[it], values[it + 1], values[it + 2]) }

/** A value that is zero where a relation holds, and its derivative by each coordinate it reads. */
private class SpaceTerm(val value: Double, val partials: List<Pair<Int, Double>>)

/** The coordinate of [point] along [axis] and the derivative of a value by it, as a partial. */
private fun partial(point: Int, axis: Int, derivative: Double) = AXES * point + axis to derivative

// A point's coordinates: x, y and z.
private const val AXES = 3

/** The partials of `v · (b - a)` by the coordinates of [a] and [b]. */
private fun spanPartials(a: Int, b: Int, v: Vec3): List<Pair<Int, Double>> =
    (0..2).flatMap { axis -> listOf(partial(b, axis, v.component(axis)), partial(a, axis, -v.component(axis))) }

/** The partials of `v · p` by the coordinates of [point]. */
private fun pointPartials(point: Int, v: Vec3): List<Pair<Int, Double>> = (0..2).map { partial(point, it, v.component(it)) }

/** Two unit vectors square to the unit [direction] and to each other. */
private fun across(direction: Vec3): Pair<Vec3, Vec3> {
    val u = direction.anyPerpendicular().normalized()
    return u to (direction cross u).normalized()
}

private fun spaceTerms(relation: SpaceRelation, values: DoubleArray): List<SpaceTerm> {
    val at = { point: Int -> pointOf(values, point) }
    return when (relation) {
        is SpaceRelation.Coincident -> (0..2).map { axis ->
            SpaceTerm(
                at(relation.b).component(axis) - at(relation.a).component(axis),
                listOf(partial(relation.b, axis, 1.0), partial(relation.a, axis, -1.0)),
            )
        }
        is SpaceRelation.Pinned -> (0..2).map { axis ->
            SpaceTerm(at(relation.point).component(axis) - relation.at.component(axis), listOf(partial(relation.point, axis, 1.0)))
        }
        is SpaceRelation.Distance -> {
            val span = at(relation.b) - at(relation.a)
            listOf(radial(span, relation.distance) { spanPartials(relation.a, relation.b, it) })
        }
        is SpaceRelation.Along -> {
            val span = at(relation.b) - at(relation.a)
            across(relation.direction).toList().map { side -> SpaceTerm(side dot span, spanPartials(relation.a, relation.b, side)) }
        }
        is SpaceRelation.Parallel -> parallelTerms(relation, at)
        is SpaceRelation.Perpendicular -> {
            val one = at(relation.b) - at(relation.a)
            val other = at(relation.d) - at(relation.c)
            listOf(SpaceTerm(one dot other, spanPartials(relation.a, relation.b, other) + spanPartials(relation.c, relation.d, one)))
        }
        is SpaceRelation.Angle -> angleTerms(relation, at)
        is SpaceRelation.OnPlane -> listOf(
            SpaceTerm(
                ((at(relation.point) - relation.origin) dot relation.normal) - relation.distance,
                pointPartials(relation.point, relation.normal),
            ),
        )
        is SpaceRelation.ParallelToPlane -> {
            val span = at(relation.b) - at(relation.a)
            listOf(SpaceTerm(span dot relation.normal, spanPartials(relation.a, relation.b, relation.normal)))
        }
        is SpaceRelation.OnLine -> {
            val off = at(relation.point) - relation.origin
            across(relation.direction).toList().map { side -> SpaceTerm(side dot off, pointPartials(relation.point, side)) }
        }
        is SpaceRelation.OnCylinder -> {
            val off = at(relation.point) - relation.origin
            listOf(radial(off - relation.axis * (off dot relation.axis), relation.radius) { pointPartials(relation.point, it) })
        }
        is SpaceRelation.OnCone -> listOf(coneTerm(relation, at(relation.point)))
        is SpaceRelation.OnTorus -> listOf(torusTerm(relation, at(relation.point)))
        is SpaceRelation.OnSphere -> listOf(
            radial(at(relation.point) - relation.centre, relation.radius) {
                pointPartials(relation.point, it)
            },
        )
    }
}

/**
 * How far the length of [out] is from [wanted], its partials those [partials] gives for the unit direction of [out];
 * where [out] is nothing, its direction is none and it reads no coordinate.
 */
private fun radial(out: Vec3, wanted: Double, partials: (Vec3) -> List<Pair<Int, Double>>): SpaceTerm {
    val length = out.length
    return if (length > 0.0) SpaceTerm(length - wanted, partials(out / length)) else SpaceTerm(-wanted, emptyList())
}

/** How far a point at [p] is off a cone, along the cone's normal, by how each coordinate moves it. */
private fun coneTerm(relation: SpaceRelation.OnCone, p: Vec3): SpaceTerm {
    val off = p - relation.origin
    val height = off dot relation.axis
    val out = off - relation.axis * height
    val across = out.length
    val scale = 1 / sqrt(1 + relation.slope * relation.slope)
    val value = (across - relation.radius - relation.slope * height) * scale
    if (across == 0.0) return SpaceTerm(value, pointPartials(relation.point, relation.axis * (-relation.slope * scale)))
    return SpaceTerm(value, pointPartials(relation.point, (out / across - relation.axis * relation.slope) * scale))
}

/** How far a point at [p] is off a torus's tube, by how each coordinate moves it. */
private fun torusTerm(relation: SpaceRelation.OnTorus, p: Vec3): SpaceTerm {
    val off = p - relation.centre
    val height = off dot relation.axis
    val out = off - relation.axis * height
    val across = out.length
    val outward = if (across > 0.0) out / across else relation.axis.anyPerpendicular().normalized()
    val tube = outward * (across - relation.major) + relation.axis * height
    return radial(tube, relation.minor) { pointPartials(relation.point, it) }
}

/** Two lines parallel: the cross product of their spans, each of whose three parts is nothing where they are. */
private fun parallelTerms(relation: SpaceRelation.Parallel, at: (Int) -> Vec3): List<SpaceTerm> {
    val p = at(relation.b) - at(relation.a)
    val q = at(relation.d) - at(relation.c)
    // (p × q)ₖ = p_i q_j - p_j q_i, for (i, j, k) each turn of (x, y, z).
    return listOf(Triple(1, 2, 0), Triple(2, 0, 1), Triple(0, 1, 2)).map { (i, j, _) ->
        val value = p.component(i) * q.component(j) - p.component(j) * q.component(i)
        val partials = listOf(
            partial(relation.b, i, q.component(j)),
            partial(relation.a, i, -q.component(j)),
            partial(relation.b, j, -q.component(i)),
            partial(relation.a, j, q.component(i)),
            partial(relation.d, j, p.component(i)),
            partial(relation.c, j, -p.component(i)),
            partial(relation.d, i, -p.component(j)),
            partial(relation.c, i, p.component(j)),
        )
        SpaceTerm(value, partials)
    }
}

/** Two lines at an angle: the cosine between their spans less the angle's, by how each end moves it. */
private fun angleTerms(relation: SpaceRelation.Angle, at: (Int) -> Vec3): List<SpaceTerm> {
    val p = at(relation.b) - at(relation.a)
    val q = at(relation.d) - at(relation.c)
    val lp = p.length
    val lq = q.length
    if (lp == 0.0 || lq == 0.0) return listOf(SpaceTerm(1.0, emptyList()))
    val cosine = (p dot q) / (lp * lq)
    // d cos / d p = q / (|p||q|) - cos p / |p|², and the same for q.
    val byP = q / (lp * lq) - p * (cosine / (lp * lp))
    val byQ = p / (lp * lq) - q * (cosine / (lq * lq))
    return listOf(
        SpaceTerm(
            cosine - cos(relation.angle),
            spanPartials(relation.a, relation.b, byP) + spanPartials(relation.c, relation.d, byQ),
        ),
    )
}

/** Relations, by index, that share points that move, and the points they hold: solved apart from the rest. */
private class SpacePiece(val relations: List<Int>, val points: Set<Int>) {
    /** The system of this piece alone: every point not of it held where it is. */
    fun alone(system: SpaceSystem) =
        SpaceSystem(system.points, system.fixed + (system.points.indices - points), relations.map(system.relations::get))
}

/** [system]'s relations in pieces that share no point that moves, each in the order of its relations. */
private fun piecesOf(system: SpaceSystem): List<SpacePiece> {
    val up = IntArray(system.points.size) { it }
    fun root(at: Int): Int = if (up[at] == at) at else root(up[at]).also { up[at] = it }
    val moving = system.relations.map { relation -> pointsOf(relation).filterNot { it in system.fixed } }
    moving.forEach { points -> points.zipWithNext().forEach { (a, b) -> up[root(b)] = root(a) } }
    // A relation of fixed points alone is a piece of its own: it holds, or it conflicts.
    return system.relations.indices.groupBy { moving[it].firstOrNull()?.let(::root) ?: -1 - it }.values
        .map { relations -> SpacePiece(relations, relations.flatMapTo(HashSet()) { pointsOf(system.relations[it]) }) }
}

/** The points [relation] holds. */
private fun pointsOf(relation: SpaceRelation): List<Int> = when (relation) {
    is SpaceRelation.Coincident -> listOf(relation.a, relation.b)
    is SpaceRelation.Distance -> listOf(relation.a, relation.b)
    is SpaceRelation.Along -> listOf(relation.a, relation.b)
    is SpaceRelation.Parallel -> listOf(relation.a, relation.b, relation.c, relation.d)
    is SpaceRelation.Perpendicular -> listOf(relation.a, relation.b, relation.c, relation.d)
    is SpaceRelation.Angle -> listOf(relation.a, relation.b, relation.c, relation.d)
    is SpaceRelation.ParallelToPlane -> listOf(relation.a, relation.b)
    is SpaceRelation.OnPlane -> listOf(relation.point)
    is SpaceRelation.OnLine -> listOf(relation.point)
    is SpaceRelation.OnCylinder -> listOf(relation.point)
    is SpaceRelation.OnSphere -> listOf(relation.point)
    is SpaceRelation.OnCone -> listOf(relation.point)
    is SpaceRelation.OnTorus -> listOf(relation.point)
    is SpaceRelation.Pinned -> listOf(relation.point)
}
