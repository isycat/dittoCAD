package dittocad.constraints

import dittocad.kernel.math.Vec2
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A relation among a sketch's points and radii, each given by its index in the [SketchSystem]. A line is the two
 * points it runs between; a circle or an arc is its centre point and its radius.
 */
sealed interface SketchRelation {
    data class Coincident(val a: Int, val b: Int) : SketchRelation

    data class Horizontal(val a: Int, val b: Int) : SketchRelation

    data class Vertical(val a: Int, val b: Int) : SketchRelation

    /** The line from [a] to [b] runs the way the line from [c] to [d] does, or against it. */
    data class Parallel(val a: Int, val b: Int, val c: Int, val d: Int) : SketchRelation

    data class Perpendicular(val a: Int, val b: Int, val c: Int, val d: Int) : SketchRelation

    data class EqualLength(val a: Int, val b: Int, val c: Int, val d: Int) : SketchRelation

    data class Distance(val a: Int, val b: Int, val distance: Double) : SketchRelation

    /** [b] lies [distance] to the right of [a]: left when it is negative. */
    data class HorizontalDistance(val a: Int, val b: Int, val distance: Double) : SketchRelation

    /** [b] lies [distance] above [a]: below when it is negative. */
    data class VerticalDistance(val a: Int, val b: Int, val distance: Double) : SketchRelation

    data class Radius(val radius: Int, val value: Double) : SketchRelation

    data class EqualRadius(val a: Int, val b: Int) : SketchRelation

    data class OnLine(val point: Int, val a: Int, val b: Int) : SketchRelation

    data class OnCircle(val point: Int, val centre: Int, val radius: Int) : SketchRelation

    /**
     * The line through [a] and [b] touches the circle around [centre], which lies to its left when [left], else to its
     * right; with a [gap], it passes that far clear of it.
     */
    data class Tangent(val a: Int, val b: Int, val centre: Int, val radius: Int, val left: Boolean, val gap: Double = 0.0) : SketchRelation

    /**
     * The circles round [a] and [b], of radii [radiusA] and [radiusB] (a point where none), [gap] apart where nearest:
     * outside each other, or where [inside], b's within a's; [a] and [b] one point where they are round one centre.
     */
    data class RoundGap(val a: Int, val radiusA: Int?, val b: Int, val radiusB: Int?, val gap: Double, val inside: Boolean) :
        SketchRelation

    /** [point] [distance] to the left of the line from [a] to [b], or to its right where not [left]. */
    data class OnSide(val point: Int, val a: Int, val b: Int, val distance: Double, val left: Boolean) : SketchRelation

    data class Pinned(val point: Int, val at: Vec2) : SketchRelation

    /** [p] and [q] each [distance] to the left of the line from [a] to [b], or to its right where not [left]. */
    data class OffsetLine(val p: Int, val q: Int, val a: Int, val b: Int, val distance: Double, val left: Boolean) : SketchRelation

    /** Radius [outer] [distance] more than radius [inner], or less where not [outward]. */
    data class OffsetRadius(val outer: Int, val inner: Int, val distance: Double, val outward: Boolean) : SketchRelation

    /** [p] and [q] mirror each other about the line through [a] and [b]: as far either side of it, level along it. */
    data class Symmetric(val p: Int, val q: Int, val a: Int, val b: Int) : SketchRelation

    /** The line from [a] to [b] turned [turn] radians, anticlockwise, to the line from [c] to [d], or a half turn more. */
    data class Angle(val a: Int, val b: Int, val c: Int, val d: Int, val turn: Double) : SketchRelation
}

/** A sketch to solve: its points where they are now, its radii, the points that stay where they are, and the relations. */
class SketchSystem(val points: List<Vec2>, val radii: List<Double>, val fixed: Set<Int>, val relations: List<SketchRelation>)

/** What solving a sketch found: where every point and radius ended up, and how the relations hold there. */
sealed interface SketchSolution {
    val points: List<Vec2>
    val radii: List<Double>

    /**
     * Every relation holds. [freedom] counts the ways the sketch can still move; [freePoints] and [freeRadii] are those
     * that can; [redundant] lists, by index, relations the others already imply: they hold, so they are no conflict.
     * [motions] says which ways each free point can go: one direction, a unit vector, where it can only slide along a
     * line, or both axes where it can go anywhere in the plane.
     */
    data class Solved(
        override val points: List<Vec2>,
        override val radii: List<Double>,
        val freedom: Int,
        val freePoints: Set<Int>,
        val freeRadii: Set<Int>,
        val redundant: List<Int>,
        val motions: Map<Int, List<Vec2>> = emptyMap(),
    ) : SketchSolution

    /** No sketch satisfies the relations; [conflicting] is a smallest set of them, by index, that cannot hold together. */
    data class Conflict(
        override val points: List<Vec2>,
        override val radii: List<Double>,
        val conflicting: List<Int>,
        val residual: Double,
    ) : SketchSolution

    /**
     * Solving stopped after the [steps] its unknowns allow with the relations neither holding nor settled where no step
     * brings them closer, so where it got to answers nothing.
     */
    data class Unsettled(override val points: List<Vec2>, override val radii: List<Double>, val steps: Int) : SketchSolution
}

/**
 * Solves sketches by Levenberg–Marquardt from where their points are, so the solution found is the one nearest what was
 * drawn. Each relation gives its equations' derivatives exactly; the rank of their Jacobian at the solution gives the
 * remaining freedom, what can still move, and which relations are redundant. Each relaxation may take [stepsPerUnknown]
 * steps for each unknown, and one more set of them; a sketch that has not settled by then is [SketchSolution.Unsettled].
 */
class SketchSolver(private val tolerance: Double = 1e-9, private val stepsPerUnknown: Int = STEPS_PER_UNKNOWN) {
    fun solve(system: SketchSystem): SketchSolution {
        val unknowns = Unknowns(system)
        val limit = stepsPerUnknown * (unknowns.count + 1)
        val relaxed = relax(system, unknowns, system.relations.indices.toList(), limit)
        val (points, radii) = unknowns.split(relaxed.values)
        val conflicting = if (relaxed.settled && relaxed.residual > tolerance) conflictingSet(system, unknowns, limit) else emptyList()
        return when {
            !relaxed.settled || conflicting == null -> SketchSolution.Unsettled(points, radii, limit)
            relaxed.residual > tolerance -> SketchSolution.Conflict(points, radii, conflicting, relaxed.residual)
            else -> analyse(system, unknowns, relaxed.values)
        }
    }

    /** Where relaxing got to, and whether it settled there: the relations hold, or no step brings them closer. */
    private class Relaxed(val values: DoubleArray, val residual: Double, val settled: Boolean)

    private data class Iterate(val values: DoubleArray, val residuals: DoubleArray, val damping: Double, val settled: Boolean = false)

    /** [system] relaxed until the relations [active] hold, or until steps no longer bring them closer, within [limit] steps. */
    private fun relax(system: SketchSystem, unknowns: Unknowns, active: List<Int>, limit: Int): Relaxed {
        fun next(at: Iterate): Iterate? {
            if (at.settled) return null
            if (norm(at.residuals) <= tolerance) return at.copy(settled = true)
            val step = dampedStep(jacobian(system, unknowns, at.values, active), at.residuals, at.damping)
            if (norm(step) < STEP_FLOOR) return at.copy(settled = true)
            val trial = unknowns.moved(at.values, step)
            val residuals = residuals(system, trial, active)
            return if (norm(residuals) < norm(at.residuals)) {
                Iterate(trial, residuals, maxOf(at.damping / DAMPING_DOWN, MIN_DAMPING))
            } else {
                at.copy(damping = at.damping * DAMPING_UP)
            }
        }
        val start = unknowns.start()
        val last = generateSequence(
            Iterate(start, residuals(system, start, active), INITIAL_DAMPING),
            ::next,
        ).take(limit + 2).last()
        return Relaxed(last.values, norm(last.residuals), last.settled)
    }

    private fun residuals(system: SketchSystem, values: DoubleArray, active: List<Int>): DoubleArray =
        active.flatMap { termsOf(system.relations[it], Coordinates(system, values)) }.map { it.value }.toDoubleArray()

    private fun jacobian(system: SketchSystem, unknowns: Unknowns, values: DoubleArray, active: List<Int>): Matrix {
        val terms = active.flatMap { termsOf(system.relations[it], Coordinates(system, values)) }
        val matrix = Matrix(terms.size, unknowns.count)
        terms.forEachIndexed { row, term ->
            term.partials.forEach { (coordinate, derivative) ->
                unknowns.column(coordinate)?.let {
                    matrix[row, it] =
                        matrix[row, it] + derivative
                }
            }
        }
        return matrix
    }

    private fun analyse(system: SketchSystem, unknowns: Unknowns, values: DoubleArray): SketchSolution.Solved {
        val all = system.relations.indices.toList()
        val jacobian = jacobian(system, unknowns, values, all)
        val independent = independentRows(jacobian).toSet()
        val firstRows = system.relations.runningFold(0) { row, relation -> row + termsOf(relation, Coordinates(system, values)).size }
        val redundant = all.filter { index -> (firstRows[index] until firstRows[index + 1]).none { it in independent } }
        val basis = nullSpace(jacobian)
        val moving = basis.flatMap { direction -> direction.indices.filter { abs(direction[it]) > FREE } }.toSet()
        val (points, radii) = unknowns.split(values)
        val motions = points.indices.associateWith { point ->
            val x = unknowns.column(2 * point)
            val y = unknowns.column(2 * point + 1)
            motionOf(basis.map { Vec2(x?.let(it::get) ?: 0.0, y?.let(it::get) ?: 0.0) })
        }.filterValues { it.isNotEmpty() }
        return SketchSolution.Solved(
            points,
            radii,
            freedom = jacobian.columns - independent.size,
            freePoints = moving.mapNotNull { unknowns.pointOf(it) }.toSet(),
            freeRadii = moving.mapNotNull { unknowns.radiusOf(it) }.toSet(),
            redundant = redundant,
            motions = motions,
        )
    }

    /**
     * The ways a point can go, from how each of the free directions of the whole sketch, [moves], moves it: none, one
     * direction where all of them move it along one line, or both axes.
     */
    private fun motionOf(moves: List<Vec2>): List<Vec2> {
        // The spread of the moves, a 2 by 2 matrix [[xx, xy], [xy, yy]], and its two eigenvalues.
        val xx = moves.sumOf { it.x * it.x }
        val xy = moves.sumOf { it.x * it.y }
        val yy = moves.sumOf { it.y * it.y }
        val half = (xx + yy) / 2
        val spread = sqrt(((xx - yy) / 2).let { it * it } + xy * xy)
        val most = half + spread
        val least = half - spread
        return when {
            most <= FREE * FREE -> emptyList()
            least > most * ONE_WAY -> listOf(Vec2(1.0, 0.0), Vec2(0.0, 1.0))
            // The eigenvector of the larger eigenvalue: the one line the point moves along.
            else -> listOf(
                (if (xx >= yy) Vec2(most - yy, xy) else Vec2(xy, most - xx)).let { it * (1 / it.length) },
            )
        }
    }

    /**
     * A smallest set of relations that cannot all hold: each is dropped in turn and kept only if dropping it resolves the
     * conflict. Null when a relaxation on the way did not settle, so what it would have shown is not known.
     */
    private fun conflictingSet(system: SketchSystem, unknowns: Unknowns, limit: Int): List<Int>? =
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
        const val DAMPING_DOWN = 3.0
        const val DAMPING_UP = 4.0
        const val STEP_FLOOR = 1e-15

        // How far a direction the relations allow must move a coordinate for it to count as free.
        const val FREE = 1e-6

        // How much less a point may move across its main direction than along it, squared, and still go only one way.
        const val ONE_WAY = 1e-8
    }
}

/**
 * The sketch's coordinates, each point's x and y and then each radius, and which of them are unknowns: all but the
 * coordinates of the points that stay where they are.
 */
private class Unknowns(private val system: SketchSystem) {
    private val coordinates = 2 * system.points.size + system.radii.size
    private val free = (0 until coordinates).filterNot { it < 2 * system.points.size && it / 2 in system.fixed }
    private val columns = free.withIndex().associate { (column, coordinate) -> coordinate to column }

    val count: Int get() = free.size

    fun column(coordinate: Int): Int? = columns[coordinate]

    fun pointOf(column: Int): Int? = free[column].takeIf { it < 2 * system.points.size }?.let { it / 2 }

    fun radiusOf(column: Int): Int? = free[column].takeIf { it >= 2 * system.points.size }?.let { it - 2 * system.points.size }

    /** Every coordinate as the sketch gives it. */
    fun start(): DoubleArray = DoubleArray(coordinates) { coordinate ->
        when {
            coordinate < 2 * system.points.size -> system.points[coordinate / 2].let { if (coordinate % 2 == 0) it.x else it.y }
            else -> system.radii[coordinate - 2 * system.points.size]
        }
    }

    fun moved(values: DoubleArray, step: DoubleArray): DoubleArray =
        values.copyOf().also { moved -> free.forEachIndexed { column, coordinate -> moved[coordinate] += step[column] } }

    fun split(values: DoubleArray): Pair<List<Vec2>, List<Double>> =
        system.points.indices.map { Vec2(values[2 * it], values[2 * it + 1]) } to
            system.radii.indices.map { values[2 * system.points.size + it] }
}

/** The coordinates of a sketch being solved, read by point and radius, and the terms the relations are built of. */
private class Coordinates(private val system: SketchSystem, private val values: DoubleArray) {
    fun point(index: Int) = Vec2(values[2 * index], values[2 * index + 1])

    fun x(point: Int) = 2 * point

    fun y(point: Int) = 2 * point + 1

    fun r(radius: Int) = 2 * system.points.size + radius

    /** Coordinate [a] less coordinate [b] less [offset]. */
    fun difference(a: Int, b: Int, offset: Double = 0.0) = Term(values[a] - values[b] - offset, listOf(a to 1.0, b to -1.0))

    fun radius(index: Int) = Term(values[r(index)], listOf(r(index) to 1.0))

    /** The distance from point [a] to point [b]. */
    fun span(a: Int, b: Int): Term {
        val along = point(b) - point(a)
        val direction = along.length.let { if (it == 0.0) Vec2(0.0, 0.0) else along * (1 / it) }
        return Term(along.length, at(b, direction) + at(a, direction * -1.0))
    }

    /** A derivative by a direction at [point], as partials by its coordinates. */
    fun at(point: Int, vector: Vec2) = listOf(x(point) to vector.x, y(point) to vector.y)
}

/** One equation of a relation: its value, zero where it holds, and its derivative by each coordinate it reads. */
private class Term(val value: Double, val partials: List<Pair<Int, Double>>) {
    operator fun minus(other: Term) = Term(
        value - other.value,
        partials + other.partials.map { (coordinate, derivative) -> coordinate to -derivative },
    )

    operator fun plus(other: Term) = Term(value + other.value, partials + other.partials)

    operator fun minus(constant: Double) = Term(value - constant, partials)

    operator fun plus(constant: Double) = Term(value + constant, partials)

    operator fun times(scale: Double) = Term(value * scale, partials.map { (coordinate, derivative) -> coordinate to derivative * scale })
}

private fun termsOf(relation: SketchRelation, c: Coordinates): List<Term> = when (relation) {
    is SketchRelation.Coincident -> listOf(c.difference(c.x(relation.a), c.x(relation.b)), c.difference(c.y(relation.a), c.y(relation.b)))
    is SketchRelation.Horizontal -> listOf(c.difference(c.y(relation.a), c.y(relation.b)))
    is SketchRelation.Vertical -> listOf(c.difference(c.x(relation.a), c.x(relation.b)))
    is SketchRelation.Distance -> listOf(c.span(relation.a, relation.b) - relation.distance)
    is SketchRelation.HorizontalDistance -> listOf(c.difference(c.x(relation.b), c.x(relation.a), relation.distance))
    is SketchRelation.VerticalDistance -> listOf(c.difference(c.y(relation.b), c.y(relation.a), relation.distance))
    is SketchRelation.Radius -> listOf(c.radius(relation.radius) - relation.value)
    is SketchRelation.EqualRadius -> listOf(c.difference(c.r(relation.a), c.r(relation.b)))
    is SketchRelation.EqualLength -> listOf(c.span(relation.a, relation.b) - c.span(relation.c, relation.d))
    is SketchRelation.Parallel -> listOf(angleTerm(relation.a to relation.b, relation.c to relation.d, c, parallel = true))
    is SketchRelation.Perpendicular -> listOf(angleTerm(relation.a to relation.b, relation.c to relation.d, c, parallel = false))
    is SketchRelation.OnLine -> listOf(sideTerm(relation.point, relation.a, relation.b, c))
    is SketchRelation.OffsetLine -> (if (relation.left) relation.distance else -relation.distance).let { side ->
        listOf(sideTerm(relation.p, relation.a, relation.b, c) - side, sideTerm(relation.q, relation.a, relation.b, c) - side)
    }
    is SketchRelation.OffsetRadius ->
        listOf(c.radius(relation.outer) - c.radius(relation.inner) - (if (relation.outward) relation.distance else -relation.distance))
    is SketchRelation.Symmetric -> listOf(
        sideTerm(relation.p, relation.a, relation.b, c) - sideTerm(relation.q, relation.a, relation.b, c) * -1.0,
        alongTerm(relation.p, relation.q, relation.a, relation.b, c),
    )
    is SketchRelation.OnCircle -> listOf(c.span(relation.centre, relation.point) - c.radius(relation.radius))
    is SketchRelation.Tangent -> listOf(
        sideTerm(relation.centre, relation.a, relation.b, c) -
            (c.radius(relation.radius) + relation.gap) * (if (relation.left) 1.0 else -1.0),
    )
    is SketchRelation.RoundGap -> {
        val a = relation.radiusA?.let(c::radius) ?: Term(0.0, emptyList())
        val b = relation.radiusB?.let(c::radius) ?: Term(0.0, emptyList())
        // Outside: the centres as far apart as both radii and the gap; inside: a's radius reaches b's round and the gap.
        // Round one centre held so by another relation, the centres' span is left out: it has no slope where they meet.
        val span = if (relation.a == relation.b) Term(0.0, emptyList()) else c.span(relation.a, relation.b)
        listOf(if (relation.inside) a - b - span - relation.gap else span - (a + b) - relation.gap)
    }
    is SketchRelation.OnSide ->
        listOf(sideTerm(relation.point, relation.a, relation.b, c) - (if (relation.left) relation.distance else -relation.distance))
    is SketchRelation.Angle -> listOf(
        angleTerm(relation.a to relation.b, relation.c to relation.d, c, parallel = true) * cos(relation.turn) -
            angleTerm(relation.a to relation.b, relation.c to relation.d, c, parallel = false) * sin(relation.turn),
    )
    is SketchRelation.Pinned -> {
        val point = c.point(relation.point)
        listOf(
            Term(point.x - relation.at.x, listOf(c.x(relation.point) to 1.0)),
            Term(point.y - relation.at.y, listOf(c.y(relation.point) to 1.0)),
        )
    }
}

/**
 * The sine of the angle between two lines for parallel, its cosine for perpendicular: zero where they hold, at any
 * length, so long lines weigh no more than short ones. An angle's term is the sine of how far the turn between them is
 * from the one asked for, made of the two: as steep at every angle, so a small angle is held as firmly as a large one.
 */
private fun angleTerm(first: Pair<Int, Int>, second: Pair<Int, Int>, c: Coordinates, parallel: Boolean): Term {
    val v = c.point(first.second) - c.point(first.first)
    val w = c.point(second.second) - c.point(second.first)
    val lengths = v.length * w.length
    if (lengths == 0.0) return Term(0.0, emptyList())
    val value = (if (parallel) v cross w else v dot w) / lengths
    // The derivatives of the cross or dot product by each line's direction, before dividing by the lengths.
    val byV = if (parallel) Vec2(w.y, -w.x) else w
    val byW = if (parallel) Vec2(-v.y, v.x) else v
    val dv = byV * (1 / lengths) - v * (value / (v dot v))
    val dw = byW * (1 / lengths) - w * (value / (w dot w))
    return Term(value, c.at(first.second, dv) + c.at(first.first, dv * -1.0) + c.at(second.second, dw) + c.at(second.first, dw * -1.0))
}

/** How far [p] lies beyond [q] along the line from [a] to [b]: none where they are level along it. */
private fun alongTerm(p: Int, q: Int, a: Int, b: Int, c: Coordinates): Term {
    val v = c.point(b) - c.point(a)
    val gap = c.point(p) - c.point(q)
    val length = v.length
    if (length == 0.0) return Term(0.0, emptyList())
    val value = (gap dot v) / length
    val dgap = v * (1 / length)
    val dv = gap * (1 / length) - v * (value / (v dot v))
    return Term(value, c.at(p, dgap) + c.at(q, dgap * -1.0) + c.at(b, dv) + c.at(a, dv * -1.0))
}

/** How far [point] lies to the left of the line from [a] to [b]: zero on it. */
private fun sideTerm(point: Int, a: Int, b: Int, c: Coordinates): Term {
    val v = c.point(b) - c.point(a)
    val q = c.point(point) - c.point(a)
    val length = v.length
    if (length == 0.0) return Term(0.0, emptyList())
    val value = (v cross q) / length
    val dq = Vec2(-v.y, v.x) * (1 / length)
    val dv = Vec2(q.y, -q.x) * (1 / length) - v * (value / (v dot v))
    return Term(value, c.at(point, dq) + c.at(b, dv) + c.at(a, (dv + dq) * -1.0))
}
