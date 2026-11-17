package dittocad.constraints

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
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

    /** [p] square off the line through [a] and [b] at [q]: level with it along the line, however far off it. */
    data class Square(val p: Int, val q: Int, val a: Int, val b: Int) : SketchRelation

    /** [to] where [from] is, turned [turn] radians anticlockwise about [centre]: a copy of a circular pattern. */
    data class Turned(val from: Int, val to: Int, val centre: Int, val turn: Double) : SketchRelation

    /** [to] [distance] on from [from] the way the line from [a] to [b] runs: a copy of a linear pattern along a line. */
    data class Stepped(val from: Int, val to: Int, val a: Int, val b: Int, val distance: Double) : SketchRelation

    /**
     * [point] on [shape] moved with [anchor], [at] of the shape where the anchor is, its start where [at] is null: a
     * spline keeps its shape, moved whole, so a point on it is held so; with no anchor, on the shape where it stands, as
     * on an edge. Past its ends, on the line its end runs on.
     */
    data class OnSpline(val point: Int, val anchor: Int?, val shape: BSplineCurve, val at: Vec2? = null) : SketchRelation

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
     * brings them closer, so where it got to answers nothing: the [unsettled] relations, by index, those of the pieces
     * that did not settle, whose points stay where they were drawn.
     */
    data class Unsettled(
        override val points: List<Vec2>,
        override val radii: List<Double>,
        val steps: Int,
        val unsettled: List<Int> = emptyList(),
    ) : SketchSolution
}

/**
 * What solving has cost, counted as it goes: the steps taken, the unknowns each step solved for, summed, and the most
 * any one step solved for. A sketch is solved a piece at a time, each piece the points and radii its relations tie
 * together, so a drag that moves one piece of a large sketch steps only that piece (owner, performance).
 */
class SolverWork {
    /** The pieces solved, rather than found as an earlier solve left them. */
    var piecesSolved: Int = 0
        internal set
    var steps: Int = 0
        internal set
    var unknownsStepped: Long = 0
        internal set
    var largestStep: Int = 0
        internal set

    internal fun stepped(unknowns: Int) {
        steps++
        unknownsStepped += unknowns
        largestStep = maxOf(largestStep, unknowns)
    }
}

/**
 * Solves sketches by Levenberg–Marquardt from where their points are, so the solution found is the one nearest what was
 * drawn. Each relation gives its equations' derivatives exactly; the rank of their Jacobian at the solution gives the
 * remaining freedom, what can still move, and which relations are redundant. The points and radii no relation ties
 * together are solved apart, each piece on its own. Each relaxation may take [stepsPerUnknown] steps for each unknown of
 * its piece, and one more set of them; a sketch that has not settled by then is [SketchSolution.Unsettled]. What the
 * solving cost is added to [work].
 */
class SketchSolver(
    private val tolerance: Double = 1e-9,
    private val stepsPerUnknown: Int = STEPS_PER_UNKNOWN,
    val work: SolverWork = SolverWork(),
) {
    fun solve(system: SketchSystem): SketchSolution {
        val start = Unknowns.start(system)
        val keyed = piecesOf(system).map { piece -> piece to piece.keyIn(system, start, tolerance to stepsPerUnknown) }
        val pieces = keyed.map { (piece, key) ->
            piece to (KeptPieces.find(key) ?: solvedPiece(system, piece).also { work.piecesSolved++ })
        }
        KeptPieces.keep(keyed.indices.associate { keyed[it].second to pieces[it].second })
        val values = start.copyOf()
        val unsettled = pieces.filter { (_, solved) -> !solved.relaxed.settled || solved.relaxed.conflicting == null }
        // A piece that did not settle stays as drawn: where relaxing left it answers nothing.
        pieces.filter { it !in unsettled }.forEach { (piece, solved) -> piece.unknowns.place(solved.values, values) }
        val (points, radii) = Unknowns.split(system, values)
        val results = pieces.map { it.second }
        val conflicting = results.filter { it.relaxed.residual > tolerance }
        return when {
            unsettled.isNotEmpty() -> SketchSolution.Unsettled(
                points,
                radii,
                unsettled.maxOf { it.second.relaxed.limit },
                unsettled.flatMap { it.first.relations }.sorted(),
            )
            conflicting.isNotEmpty() -> SketchSolution.Conflict(
                points,
                radii,
                conflicting.flatMap { it.relaxed.conflicting.orEmpty() }.sorted(),
                sqrt(conflicting.sumOf { it.relaxed.residual * it.relaxed.residual }),
            )
            else -> results.mapNotNull { it.analysis }.let { parts ->
                SketchSolution.Solved(
                    points,
                    radii,
                    freedom = parts.sumOf { it.freedom },
                    freePoints = parts.flatMapTo(HashSet()) { it.freePoints },
                    freeRadii = parts.flatMapTo(HashSet()) { it.freeRadii },
                    redundant = parts.flatMap { it.redundant }.sorted(),
                    motions = parts.flatMap { it.motions.entries }.associate { it.key to it.value },
                )
            }
        }
    }

    /**
     * A piece solved: where its unknowns ended up, in its own order, how relaxing went, and, where its relations hold,
     * what it leaves free.
     */
    private class SolvedPiece(val values: DoubleArray, val relaxed: PieceRelaxed, val analysis: Analysis?)

    /** What a piece leaves free and repeats, as [SketchSolution.Solved] says it of the whole sketch. */
    private class Analysis(
        val freedom: Int,
        val freePoints: Set<Int>,
        val freeRadii: Set<Int>,
        val redundant: List<Int>,
        val motions: Map<Int, List<Vec2>>,
    )

    private fun solvedPiece(system: SketchSystem, piece: Piece): SolvedPiece {
        val relaxed = relaxPiece(system, piece)
        val holds = relaxed.settled && relaxed.conflicting != null && relaxed.residual <= tolerance
        return SolvedPiece(
            piece.unknowns.taken(relaxed.values),
            relaxed,
            if (holds) analyse(system, piece, relaxed.values) else null,
        )
    }

    /** One piece of a sketch: the unknowns its relations, by index, tie together. */
    private class Piece(val unknowns: Unknowns, val relations: List<Int>) {
        /**
         * All solving this piece of [system] reads, drawn at [start]: its relations, its unknowns and where they start,
         * where the fixed points its relations read stand, and how it is [solving]. Two pieces with one key solve alike.
         */
        fun keyIn(system: SketchSystem, start: DoubleArray, solving: Pair<Double, Int>): PieceKey {
            val read = relations.flatMap { readsOf(system.relations[it]).first }.filter { it in system.fixed }.distinct().sorted()
            return PieceKey(
                relations.map { system.relations[it] },
                unknowns.coordinates,
                unknowns.taken(start).toList() + read.flatMap { listOf(start[2 * it], start[2 * it + 1]) },
                read,
                solving,
            )
        }
    }

    /** A piece relaxed within [limit] steps, and where its relations do not hold, a smallest set of them that cannot. */
    private class PieceRelaxed(val relaxed: Relaxed, val conflicting: List<Int>?, val limit: Int) {
        val settled get() = relaxed.settled
        val residual get() = relaxed.residual
        val values get() = relaxed.values
    }

    private fun relaxPiece(system: SketchSystem, piece: Piece): PieceRelaxed {
        val limit = stepsPerUnknown * (piece.unknowns.count + 1)
        val relaxed = relax(system, piece.unknowns, piece.relations, limit)
        val conflicting =
            if (relaxed.settled && relaxed.residual > tolerance) conflictingSet(system, piece, limit) else emptyList()
        return PieceRelaxed(relaxed, conflicting, limit)
    }

    /**
     * [system] in pieces: the points and radii each set of relations ties together, and the relations among them, a
     * point no relation reads a piece of its own; the relations that read nothing that can move, one piece more.
     */
    private fun piecesOf(system: SketchSystem): List<Piece> {
        val pointCount = system.points.size
        val joined = Joined(pointCount + system.radii.size)
        // Each relation's moving unknowns joined in a chain, and the first of them kept: a drag step of a sketch of
        // 1,500 curves splits it into hundreds of pieces, without a list or a boxed number for each relation.
        val first = IntArray(system.relations.size) { -1 }
        system.relations.forEachIndexed { index, relation ->
            val (points, radii) = readsOf(relation)
            var previous = -1
            val join = { node: Int ->
                if (previous >= 0) joined.join(previous, node) else first[index] = node
                previous = node
            }
            points.forEach { if (it !in system.fixed) join(it) }
            radii.forEach { join(pointCount + it) }
        }
        // Pieces in the order of their first unknown, as each unknown's coordinates are in order.
        val membersOf = LinkedHashMap<Int, MutableList<Int>>()
        for (node in 0 until joined.size) {
            if (node < pointCount && node in system.fixed) continue
            val coordinates = membersOf.getOrPut(joined.root(node)) { ArrayList() }
            if (node < pointCount) coordinates.addAll(listOf(2 * node, 2 * node + 1)) else coordinates += pointCount + node
        }
        val relationsOf = HashMap<Int, MutableList<Int>>()
        first.forEachIndexed { index, node -> relationsOf.getOrPut(if (node < 0) -1 else joined.root(node)) { ArrayList() } += index }
        val pieces = membersOf.map { (rootOf, coordinates) -> Piece(Unknowns(system, coordinates), relationsOf[rootOf].orEmpty()) }
        return pieces + listOfNotNull(relationsOf[-1]?.let { Piece(Unknowns(system, emptyList()), it) })
    }

    /** Which of [size] unknowns are joined, by relations that read them together. */
    private class Joined(val size: Int) {
        private val parent = IntArray(size) { it }

        fun root(node: Int): Int {
            var at = node
            while (parent[at] != at) at = parent[at].also { parent[at] = parent[parent[at]] }
            return at
        }

        fun join(a: Int, b: Int) {
            parent[root(a)] = root(b)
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
            work.stepped(unknowns.count)
            val step = sparseDampedStep(rowsOf(system, unknowns, at.values, active), at.residuals, unknowns.count, at.damping)
            if (norm(step) < STEP_FLOOR) return at.copy(settled = true)
            val trial = unknowns.moved(at.values, step)
            val residuals = residuals(system, trial, active)
            return if (norm(residuals) < norm(at.residuals)) {
                Iterate(trial, residuals, maxOf(at.damping / DAMPING_DOWN, MIN_DAMPING))
            } else {
                at.copy(damping = at.damping * DAMPING_UP)
            }
        }
        val start = Unknowns.start(system)
        val last = generateSequence(
            Iterate(start, residuals(system, start, active), INITIAL_DAMPING),
            ::next,
        ).take(limit + 2).last()
        return Relaxed(last.values, norm(last.residuals), last.settled)
    }

    private fun residuals(system: SketchSystem, values: DoubleArray, active: List<Int>): DoubleArray =
        active.flatMap { termsOf(system.relations[it], Coordinates(system, values)) }.map { it.value }.toDoubleArray()

    /** The Jacobian's rows, each its derivatives by the unknowns' columns it reads, those it reads twice summed. */
    private fun rowsOf(system: SketchSystem, unknowns: Unknowns, values: DoubleArray, active: List<Int>): List<SparseRow> =
        active.flatMap { termsOf(system.relations[it], Coordinates(system, values)) }.map { term ->
            val summed = LinkedHashMap<Int, Double>()
            term.partials.forEach { (coordinate, derivative) ->
                unknowns.column(coordinate)?.let { summed[it] = (summed[it] ?: 0.0) + derivative }
            }
            SparseRow(summed.keys.toIntArray(), summed.values.toDoubleArray())
        }

    private fun jacobian(system: SketchSystem, unknowns: Unknowns, values: DoubleArray, active: List<Int>): Matrix {
        val rows = rowsOf(system, unknowns, values, active)
        val matrix = Matrix(rows.size, unknowns.count)
        rows.forEachIndexed { row, sparse -> sparse.columns.forEachIndexed { at, column -> matrix[row, column] = sparse.values[at] } }
        return matrix
    }

    private fun analyse(system: SketchSystem, piece: Piece, values: DoubleArray): Analysis {
        val unknowns = piece.unknowns
        val jacobian = jacobian(system, unknowns, values, piece.relations)
        val space = rowSpace(jacobian)
        val independent = space.independent.toSet()
        val firstRows = piece.relations.runningFold(0) { row, relation ->
            row + termsOf(system.relations[relation], Coordinates(system, values)).size
        }
        val redundant = piece.relations.indices.filter { at -> (firstRows[at] until firstRows[at + 1]).none { it in independent } }
            .map { piece.relations[it] }
        // What can move, from the projection onto the directions the relations leave free: no basis of them is needed.
        val moving = (0 until unknowns.count).filter { space.nullProjection(it, it) > FREE * FREE }
        val motions = unknowns.points().associateWith { point ->
            val x = unknowns.column(2 * point)
            val y = unknowns.column(2 * point + 1)
            val spread = { a: Int?, b: Int? -> if (a == null || b == null) 0.0 else space.nullProjection(a, b) }
            motionOf(spread(x, x), spread(x, y), spread(y, y))
        }.filterValues { it.isNotEmpty() }
        return Analysis(
            freedom = jacobian.columns - independent.size,
            freePoints = moving.mapNotNull { unknowns.pointOf(it) }.toSet(),
            freeRadii = moving.mapNotNull { unknowns.radiusOf(it) }.toSet(),
            redundant = redundant,
            motions = motions,
        )
    }

    /**
     * The ways a point can go, from the spread of how the free directions of the sketch move it, the 2 by 2 matrix
     * [[xx, xy], [xy, yy]]: none, one direction where all of them move it along one line, or both axes.
     */
    private fun motionOf(xx: Double, xy: Double, yy: Double): List<Vec2> {
        // The spread's two eigenvalues.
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
     * A smallest set of the relations of [piece] that cannot all hold: each is dropped in turn and kept only if dropping
     * it resolves the conflict. Null when a relaxation on the way did not settle, so what it would have shown is not known.
     */
    private fun conflictingSet(system: SketchSystem, piece: Piece, limit: Int): List<Int>? =
        piece.relations.fold<Int, List<Int>?>(piece.relations) { kept, index ->
            kept?.let {
                val without = kept - index
                val relaxed = relax(system, piece.unknowns, without, limit)
                when {
                    !relaxed.settled -> null
                    relaxed.residual > tolerance -> without
                    else -> kept
                }
            }
        }

    /**
     * The pieces the last few sketches solved to, by what they were solved from: a drag moves a piece or a few of a large
     * sketch, and the rest, as they were, are taken as they were solved, neither relaxed nor analysed again.
     */
    @OptIn(ExperimentalAtomicApi::class)
    private object KeptPieces {
        private val solves = AtomicReference(emptyList<Map<PieceKey, SolvedPiece>>())

        fun find(key: PieceKey): SolvedPiece? = solves.load().firstNotNullOfOrNull { it[key] }

        fun keep(solve: Map<PieceKey, SolvedPiece>) {
            val kept = solves.load()
            solves.store((listOf(solve) + kept).take(KEPT_SOLVES))
        }

        // As many sketches as are commonly solved in turn, a sketch and those it is drawn on or beside.
        private const val KEPT_SOLVES = 8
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
 * The sketch's coordinates, each point's x and y and then each radius, and which of them are the unknowns of one piece
 * being solved, [free], in order: the rest stay as they are while it is.
 */
private class Unknowns(private val system: SketchSystem, private val free: List<Int>) {
    private val columns = free.withIndex().associate { (column, coordinate) -> coordinate to column }
    private val pointCoordinates = 2 * system.points.size

    val count: Int get() = free.size

    fun column(coordinate: Int): Int? = columns[coordinate]

    fun pointOf(column: Int): Int? = free[column].takeIf { it < pointCoordinates }?.let { it / 2 }

    fun radiusOf(column: Int): Int? = free[column].takeIf { it >= pointCoordinates }?.let { it - pointCoordinates }

    /** The points whose coordinates are among the unknowns. */
    fun points(): List<Int> = free.filter { it < pointCoordinates }.map { it / 2 }.distinct()

    fun moved(values: DoubleArray, step: DoubleArray): DoubleArray =
        values.copyOf().also { moved -> free.forEachIndexed { column, coordinate -> moved[coordinate] += step[column] } }

    /** The unknowns' coordinates, in order. */
    val coordinates: List<Int> get() = free

    /** The unknowns' values in [values], in order. */
    fun taken(values: DoubleArray): DoubleArray = DoubleArray(free.size) { values[free[it]] }

    /** [into] with the unknowns at [taken], given in order. */
    fun place(taken: DoubleArray, into: DoubleArray) = free.forEachIndexed { at, coordinate -> into[coordinate] = taken[at] }

    companion object {
        /** Every coordinate as the sketch gives it. */
        fun start(system: SketchSystem): DoubleArray = DoubleArray(2 * system.points.size + system.radii.size) { coordinate ->
            when {
                coordinate < 2 * system.points.size -> system.points[coordinate / 2].let { if (coordinate % 2 == 0) it.x else it.y }
                else -> system.radii[coordinate - 2 * system.points.size]
            }
        }

        fun split(system: SketchSystem, values: DoubleArray): Pair<List<Vec2>, List<Double>> =
            system.points.indices.map { Vec2(values[2 * it], values[2 * it + 1]) } to
                system.radii.indices.map { values[2 * system.points.size + it] }
    }
}

/** What a piece of a sketch is solved from, all of it: two pieces with one key solve alike, so one is solved once. */
private data class PieceKey(
    val relations: List<SketchRelation>,
    val coordinates: List<Int>,
    val values: List<Double>,
    val fixed: List<Int>,
    /** The solver's tolerance and steps for each unknown. */
    val solving: Pair<Double, Int>,
)

/** The points and radii, by index, [relation] reads. */
private fun readsOf(relation: SketchRelation): Pair<List<Int>, List<Int>> = when (relation) {
    is SketchRelation.Coincident -> listOf(relation.a, relation.b) to emptyList()
    is SketchRelation.Horizontal -> listOf(relation.a, relation.b) to emptyList()
    is SketchRelation.Vertical -> listOf(relation.a, relation.b) to emptyList()
    is SketchRelation.Distance -> listOf(relation.a, relation.b) to emptyList()
    is SketchRelation.HorizontalDistance -> listOf(relation.a, relation.b) to emptyList()
    is SketchRelation.VerticalDistance -> listOf(relation.a, relation.b) to emptyList()
    is SketchRelation.Radius -> emptyList<Int>() to listOf(relation.radius)
    is SketchRelation.EqualRadius -> emptyList<Int>() to listOf(relation.a, relation.b)
    is SketchRelation.EqualLength -> listOf(relation.a, relation.b, relation.c, relation.d) to emptyList()
    is SketchRelation.Parallel -> listOf(relation.a, relation.b, relation.c, relation.d) to emptyList()
    is SketchRelation.Perpendicular -> listOf(relation.a, relation.b, relation.c, relation.d) to emptyList()
    is SketchRelation.Angle -> listOf(relation.a, relation.b, relation.c, relation.d) to emptyList()
    is SketchRelation.OnLine -> listOf(relation.point, relation.a, relation.b) to emptyList()
    is SketchRelation.OnSide -> listOf(relation.point, relation.a, relation.b) to emptyList()
    is SketchRelation.OffsetLine -> listOf(relation.p, relation.q, relation.a, relation.b) to emptyList()
    is SketchRelation.Symmetric -> listOf(relation.p, relation.q, relation.a, relation.b) to emptyList()
    is SketchRelation.Square -> listOf(relation.p, relation.q, relation.a, relation.b) to emptyList()
    is SketchRelation.OffsetRadius -> emptyList<Int>() to listOf(relation.outer, relation.inner)
    is SketchRelation.OnCircle -> listOf(relation.point, relation.centre) to listOf(relation.radius)
    is SketchRelation.OnSpline -> listOfNotNull(relation.point, relation.anchor) to emptyList()
    is SketchRelation.Tangent -> listOf(relation.a, relation.b, relation.centre) to listOf(relation.radius)
    is SketchRelation.RoundGap -> listOf(relation.a, relation.b) to listOfNotNull(relation.radiusA, relation.radiusB)
    is SketchRelation.Pinned -> listOf(relation.point) to emptyList()
    is SketchRelation.Turned -> listOf(relation.from, relation.to, relation.centre) to emptyList()
    is SketchRelation.Stepped -> listOf(relation.from, relation.to, relation.a, relation.b) to emptyList()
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
    is SketchRelation.Square -> listOf(alongTerm(relation.p, relation.q, relation.a, relation.b, c))
    is SketchRelation.OnSpline -> listOf(onSplineTerm(relation, c))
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
    is SketchRelation.Turned -> turnedTerms(relation, c)
    is SketchRelation.Stepped -> steppedTerms(relation, c)
    is SketchRelation.Pinned -> {
        val point = c.point(relation.point)
        listOf(
            Term(point.x - relation.at.x, listOf(c.x(relation.point) to 1.0)),
            Term(point.y - relation.at.y, listOf(c.y(relation.point) to 1.0)),
        )
    }
}

/** [Turned.to] less [Turned.from] turned about [Turned.centre], along x and along y: nothing where the copy holds. */
private fun turnedTerms(relation: SketchRelation.Turned, c: Coordinates): List<Term> {
    val (cos, sin) = cos(relation.turn) to sin(relation.turn)
    val from = c.point(relation.from) - c.point(relation.centre)
    val to = c.point(relation.to) - c.point(relation.centre)
    val (p, q, o) = Triple(relation.from, relation.to, relation.centre)
    return listOf(
        Term(
            to.x - (cos * from.x - sin * from.y),
            listOf(c.x(q) to 1.0, c.x(p) to -cos, c.y(p) to sin, c.x(o) to cos - 1.0, c.y(o) to -sin),
        ),
        Term(
            to.y - (sin * from.x + cos * from.y),
            listOf(c.y(q) to 1.0, c.x(p) to -sin, c.y(p) to -cos, c.x(o) to sin, c.y(o) to cos - 1.0),
        ),
    )
}

/**
 * [Stepped.to] less [Stepped.from] less [Stepped.distance] the way its line runs, along x and along y: nothing where
 * the copy holds. A line of no length runs no way, and holds the copy where it is copied from.
 */
private fun steppedTerms(relation: SketchRelation.Stepped, c: Coordinates): List<Term> {
    val runs = c.point(relation.b) - c.point(relation.a)
    val length = runs.length
    val (p, q, a, b) = listOf(relation.from, relation.to, relation.a, relation.b)
    if (length == 0.0) return listOf(c.difference(c.x(q), c.x(p)), c.difference(c.y(q), c.y(p)))
    val d = relation.distance
    val cube = length * length * length
    // The derivatives of d (b - a) / |b - a| by b; by a, the same the other way.
    val (xx, xy, yy) = Triple(d * runs.y * runs.y / cube, -d * runs.x * runs.y / cube, d * runs.x * runs.x / cube)
    return listOf(
        Term(
            c.point(q).x - c.point(p).x - d * runs.x / length,
            listOf(c.x(q) to 1.0, c.x(p) to -1.0, c.x(b) to -xx, c.y(b) to -xy, c.x(a) to xx, c.y(a) to xy),
        ),
        Term(
            c.point(q).y - c.point(p).y - d * runs.y / length,
            listOf(c.y(q) to 1.0, c.y(p) to -1.0, c.x(b) to -xy, c.y(b) to -yy, c.x(a) to xy, c.y(a) to yy),
        ),
    )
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

/**
 * How far [OnSpline.point] lies to the left of its spline, where the spline is nearest it: zero on it. Its slope is the
 * spline's normal there, as the nearest point moves along the spline and not off it.
 */
private fun onSplineTerm(relation: SketchRelation.OnSpline, c: Coordinates): Term {
    val shape = relation.shape
    val start = relation.at ?: shape.point(shape.from).let { Vec2(it.x, it.y) }
    val at = relation.anchor?.let { c.point(relation.point) - c.point(it) + start } ?: c.point(relation.point)
    val t = shape.parameter(Vec3(at.x, at.y, 0.0))
    val (on, runs) = shape.point(t) to shape.derivative(t)
    val length = hypot(runs.x, runs.y)
    if (length == 0.0) return Term(0.0, emptyList())
    val normal = Vec2(-runs.y / length, runs.x / length)
    return Term(
        (at - Vec2(on.x, on.y)) dot normal,
        c.at(relation.point, normal) + relation.anchor?.let { c.at(it, normal * -1.0) }.orEmpty(),
    )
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
