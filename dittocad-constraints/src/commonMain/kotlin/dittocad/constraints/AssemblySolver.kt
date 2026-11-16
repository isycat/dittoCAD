package dittocad.constraints

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos

/** Parts, their placements, which are grounded, the relations between them and the limits on their motion. */
data class Assembly(
    val placements: Map<PartId, Transform>,
    val grounded: Set<PartId>,
    val relations: List<Relation>,
    val limits: List<AngleLimit> = emptyList(),
    val slides: List<LinearLimit> = emptyList(),
)

/** One way a part can still move: a translation along [direction], or a rotation about the line through [point]. */
sealed interface Motion {
    data class Translation(val direction: Vec3) : Motion

    data class Rotation(val direction: Vec3, val point: Vec3) : Motion
}

/** The outcome of placing an assembly. */
sealed interface Placement {
    val placements: Map<PartId, Transform>

    /**
     * Every relation holds. [freedom] counts the degrees of freedom left, [motions] says how each part can still move
     * on its own, and [redundant] lists relations already implied by the others: they hold, so they are no conflict.
     */
    data class Solved(
        override val placements: Map<PartId, Transform>,
        val freedom: Int,
        val motions: Map<PartId, List<Motion>>,
        val redundant: List<Relation>,
    ) : Placement

    /** No placement satisfies the relations; [conflicting] is a smallest set of them that cannot hold together. */
    data class Conflict(override val placements: Map<PartId, Transform>, val conflicting: List<Relation>, val residual: Double) : Placement
}

/**
 * Places parts so their relations hold, by Levenberg–Marquardt on rigid placements: each free part moves by a small
 * rotation about its own origin and a translation, applied and re-linearised after every accepted step. The rank of
 * the relations' Jacobian at the solution gives the remaining freedom and the directions it allows.
 */
class AssemblySolver(private val tolerance: Double = 1e-9) {
    /** How many times the relations were measured, at any placement: what solving cost. */
    internal var measured = 0
        private set

    /**
     * [assembly] placed: the parts its fixed relations hold together placed as one, without solving, and the sets of
     * parts the other relations hold each solved on its own, so a part no edit reaches costs nothing to place.
     */
    fun place(assembly: Assembly): Placement {
        val rigid = Rigid.of(assembly, tolerance) ?: return placeWhole(assembly)
        return joined(rigid, rigid.pieces().map(::placePiece))
    }

    /** [piece] placed: where nothing holds its parts and each stands fast, as it stands, measuring nothing. */
    private fun placePiece(piece: Assembly): Placement =
        if (piece.relations.isEmpty() && piece.placements.keys.all { it in piece.grounded }) {
            Placement.Solved(piece.placements, 0, emptyMap(), emptyList())
        } else {
            placeWhole(piece)
        }

    /**
     * Moves the point [grabbed] of [part], in the part's coordinates, as near [target] as the relations allow, then
     * holds every relation exactly; a limit the motion would pass stops it at the limit. Only the parts held to it move.
     */
    fun drag(assembly: Assembly, part: PartId, grabbed: Vec3, target: Vec3): Placement {
        val rigid = Rigid.of(assembly, tolerance) ?: return dragWhole(assembly, part, grabbed, target)
        val root = rigid.rootOf.getValue(part)
        val held = rigid.offsetOf.getValue(part).point(grabbed)
        return joined(
            rigid,
            rigid.pieces().map { piece -> if (root in piece.placements) dragWhole(piece, root, held, target) else placePiece(piece) },
        )
    }

    /** The placements of [rigid]'s pieces, [placed] each on its own, as one placement of all its parts. */
    private fun joined(rigid: Rigid, placed: List<Placement>): Placement {
        val roots = placed.fold(emptyMap<PartId, Transform>()) { all, piece -> all + piece.placements }
        val placements = rigid.expanded(roots)
        val conflicts = placed.filterIsInstance<Placement.Conflict>()
        if (conflicts.isNotEmpty()) {
            return Placement.Conflict(placements, rigid.original(conflicts.flatMap { it.conflicting }), conflicts.maxOf { it.residual })
        }
        val solved = placed.filterIsInstance<Placement.Solved>()
        return Placement.Solved(
            placements,
            solved.sumOf { it.freedom },
            solved.fold(emptyMap()) { all, piece -> all + piece.motions },
            rigid.original(solved.flatMap { it.redundant }) + rigid.closing,
        )
    }

    private fun placeWhole(assembly: Assembly): Placement {
        val solved = relax(assembly, assembly.placements, emptyList())
        if (solved.residual > tolerance) {
            return Placement.Conflict(solved.placements, conflictingSet(assembly), solved.residual)
        }
        return analyse(assembly, solved.placements)
    }

    private fun dragWhole(assembly: Assembly, part: PartId, grabbed: Vec3, target: Vec3): Placement {
        val goals = listOf(Goal(part, grabbed, target))
        fun pulled(within: Assembly) =
            relax(within, relax(within, assembly.placements, goals, RELAXED_WEIGHT).placements, emptyList()).placements
        val unstopped = pulled(assembly)
        val stops = assembly.limits.mapNotNull { stopFor(it, unstopped) } + assembly.slides.mapNotNull { stopFor(it, unstopped) }
        val placements = if (stops.isEmpty()) unstopped else pulled(assembly.copy(relations = assembly.relations + stops))
        return placeWhole(assembly.copy(placements = placements))
    }

    /** Likely relations between two selected references, the best fit to their current placement first. */
    fun suggest(a: Reference, b: Reference, placements: Map<PartId, Transform>): List<Relation> {
        fun at(reference: Reference) = placements.getValue(reference.part)
        return when {
            a is Reference.PlaneFace && b is Reference.PlaneFace -> listOf(Relation.Mate(a, b))
            a is Reference.Axis && b is Reference.Axis -> {
                val cosine = a.placed(at(a)).direction dot b.placed(at(b)).direction
                listOf(
                    Relation.Concentric(a, b),
                    Relation.Parallel(a, b),
                    Relation.Angle(a, b, acos(cosine.coerceIn(-1.0, 1.0))),
                )
            }
            a is Reference.Point && b is Reference.Point ->
                listOf(Relation.Coincident(a, b), Relation.Distance(a, b, a.placed(at(a)).position.distanceTo(b.placed(at(b)).position)))
            else -> emptyList()
        }
    }

    private class Goal(val part: PartId, val grabbed: Vec3, val target: Vec3)

    private class Relaxed(val placements: Map<PartId, Transform>, val residual: Double)

    private fun relax(assembly: Assembly, start: Map<PartId, Transform>, goals: List<Goal>, goalWeight: Double = 1.0): Relaxed {
        val free = start.keys.filterNot { it in assembly.grounded }.sortedBy { it.value }

        // One damped step: taken when it lowers the residual, retried with more damping when not; null once settled.
        fun next(at: Iterate): Iterate? {
            if (goals.isEmpty() && norm(at.residuals.relations) <= tolerance) return null
            val step = dampedStep(jacobian(assembly, at.placements, free, goals, goalWeight), at.residuals.all, at.damping)
            if (norm(step) < STEP_FLOOR) return null
            val trial = moved(at.placements, free, step)
            val residuals = residuals(assembly, trial, goals, goalWeight)
            return if (norm(residuals.all) < norm(at.residuals.all)) {
                Iterate(trial, residuals, maxOf(at.damping / DAMPING_DOWN, MIN_DAMPING))
            } else {
                at.copy(damping = at.damping * DAMPING_UP)
            }
        }
        val first = Iterate(start, residuals(assembly, start, goals, goalWeight), INITIAL_DAMPING)
        val last = generateSequence(first, ::next).take(MAX_ITERATIONS + 1).last()
        return Relaxed(last.placements, norm(last.residuals.relations))
    }

    private data class Iterate(val placements: Map<PartId, Transform>, val residuals: Residuals, val damping: Double)

    private class Residuals(val relations: DoubleArray, val all: DoubleArray)

    private fun residuals(assembly: Assembly, placements: Map<PartId, Transform>, goals: List<Goal>, goalWeight: Double): Residuals {
        measured++
        val relations = assembly.relations.flatMap { residualsOf(it, placements) }.toDoubleArray()
        val goalTerms = goals.flatMap { goal ->
            val reached = placements.getValue(goal.part).point(goal.grabbed) - goal.target
            listOf(reached.x, reached.y, reached.z).map { it * goalWeight }
        }
        return Residuals(relations, relations + goalTerms.toDoubleArray())
    }

    private fun jacobian(
        assembly: Assembly,
        placements: Map<PartId, Transform>,
        free: List<PartId>,
        goals: List<Goal>,
        goalWeight: Double,
    ): Matrix {
        val variables = free.size * VARIABLES_PER_PART
        fun residualsMovedBy(column: Int, by: Double) =
            residuals(assembly, moved(placements, free, DoubleArray(variables) { if (it == column) by else 0.0 }), goals, goalWeight).all
        val columns = (0 until variables).map { column ->
            val forward = residualsMovedBy(column, DIFFERENCE)
            val backward = residualsMovedBy(column, -DIFFERENCE)
            DoubleArray(forward.size) { (forward[it] - backward[it]) / (2 * DIFFERENCE) }
        }
        val rows = columns.firstOrNull()?.size ?: residuals(assembly, placements, goals, goalWeight).all.size
        return Matrix(rows, variables) { row, column -> columns[column][row] }
    }

    /** Applies a small rotation about each free part's origin and a translation, three of each per part. */
    private fun moved(placements: Map<PartId, Transform>, free: List<PartId>, step: DoubleArray): Map<PartId, Transform> =
        placements + free.mapIndexed { index, part ->
            val (spin, shift) = step.partMotion(index)
            val transform = placements.getValue(part)
            val rotated = if (spin.length <=
                STEP_FLOOR
            ) {
                transform
            } else {
                Transform.rotation(spin, spin.length, transform.translation) after transform
            }
            part to (Transform.translation(shift) after rotated)
        }

    /** The rotation vector and the translation these variables give the free part at [index]. */
    private fun DoubleArray.partMotion(index: Int): Pair<Vec3, Vec3> {
        val at = index * VARIABLES_PER_PART
        return vectorAt(at) to vectorAt(at + AXES)
    }

    private fun DoubleArray.vectorAt(at: Int) = Vec3(this[at], this[at + 1], this[at + 2])

    private fun residualsOf(relation: Relation, placements: Map<PartId, Transform>): List<Double> {
        fun at(reference: Reference) = placements.getValue(reference.part)
        return when (relation) {
            is Relation.Mate -> {
                val a = relation.a.placed(at(relation.a))
                val b = relation.b.placed(at(relation.b))
                components(a.normal + b.normal) + (((b.origin - a.origin) dot a.normal) - relation.offset)
            }
            is Relation.Concentric -> {
                val a = relation.a.placed(at(relation.a))
                val b = relation.b.placed(at(relation.b))
                components(a.direction cross b.direction) + components((b.origin - a.origin) cross a.direction)
            }
            is Relation.Parallel -> components(
                relation.a.placed(at(relation.a)).direction cross relation.b.placed(at(relation.b)).direction,
            )
            is Relation.Coincident -> components(
                relation.b.placed(at(relation.b)).position - relation.a.placed(at(relation.a)).position,
            )
            is Relation.Distance -> listOf(
                relation.a.placed(at(relation.a)).position.distanceTo(relation.b.placed(at(relation.b)).position) -
                    relation.distance,
            )
            is Relation.Offset -> listOf(offsetOf(relation.a, relation.b, placements) - relation.distance)
            is Relation.Tangent -> {
                val plane = relation.a.placed(at(relation.a))
                val axis = relation.b.placed(at(relation.b))
                listOf(((axis.origin - plane.origin) dot plane.normal) - relation.radius, axis.direction dot plane.normal)
            }
            is Relation.Fixed -> {
                val (a, b) = at(relation.a) to at(relation.b)
                listOf(Vec3.ZERO, Vec3.X, Vec3.Y).flatMap { p -> components(b.point(p) - a.point(relation.relative.point(p))) }
            }
            is Relation.Angle -> listOf(
                (relation.a.placed(at(relation.a)).direction dot relation.b.placed(at(relation.b)).direction) -
                    cos(relation.angle),
            )
        }
    }

    private fun components(v: Vec3) = listOf(v.x, v.y, v.z)

    /** A stop at the limit [limit] crosses, or null when the placement keeps within it. */
    private fun stopFor(limit: AngleLimit, placements: Map<PartId, Transform>): Relation? {
        val angle = signedAngle(limit, placements)
        return when {
            angle > limit.maximum -> Relation.Angle(limit.a, limit.b, limit.maximum)
            angle < limit.minimum -> Relation.Angle(limit.a, limit.b, abs(limit.minimum))
            else -> null
        }
    }

    /** A stop at the limit [limit] passes, or null when the placement keeps within it. */
    private fun stopFor(limit: LinearLimit, placements: Map<PartId, Transform>): Relation? {
        val distance = offsetOf(limit.a, limit.b, placements)
        return when {
            distance > limit.maximum -> Relation.Offset(limit.a, limit.b, limit.maximum)
            distance < limit.minimum -> Relation.Offset(limit.a, limit.b, limit.minimum)
            else -> null
        }
    }

    private fun offsetOf(a: Reference.PlaneFace, b: Reference.Point, placements: Map<PartId, Transform>): Double {
        val plane = a.placed(placements.getValue(a.part))
        return (b.placed(placements.getValue(b.part)).position - plane.origin) dot plane.normal
    }

    private fun signedAngle(limit: AngleLimit, placements: Map<PartId, Transform>): Double {
        val a = limit.a.placed(placements.getValue(limit.a.part)).direction
        val b = limit.b.placed(placements.getValue(limit.b.part)).direction
        return atan2((a cross b) dot limit.about, a dot b)
    }

    private fun analyse(assembly: Assembly, placements: Map<PartId, Transform>): Placement.Solved {
        val free = placements.keys.filterNot { it in assembly.grounded }.sortedBy { it.value }
        val jacobian = jacobian(assembly, placements, free, emptyList(), 1.0)
        val independent = independentRows(jacobian).toSet()
        val freedom = jacobian.columns - independent.size
        val firstRows = assembly.relations.runningFold(0) { row, relation -> row + residualsOf(relation, placements).size }
        val redundant = assembly.relations.filterIndexed { index, _ ->
            (firstRows[index] until firstRows[index + 1]).none { it in independent }
        }
        val motions = nullSpace(jacobian)
            .groupBy { vector -> free[vector.indices.maxBy { abs(vector[it]) } / VARIABLES_PER_PART] }
            .mapValues { (part, vectors) -> vectors.map { motionOf(it, free.indexOf(part), placements.getValue(part)) } }
        return Placement.Solved(placements, freedom, motions, redundant)
    }

    /** The motion a null-space direction gives one part: a translation, or a rotation about a line. */
    private fun motionOf(vector: DoubleArray, index: Int, placement: Transform): Motion {
        val (spin, shift) = vector.partMotion(index)
        if (spin.length < MOTION_TOLERANCE) return Motion.Translation(shift.normalized())
        val axis = spin.normalized()
        val point = placement.translation + (spin cross shift) / (spin dot spin)
        return Motion.Rotation(axis, point)
    }

    /** A smallest set of relations that cannot all hold: remove each one in turn and keep it only if dropping it resolves the conflict. */
    private fun conflictingSet(assembly: Assembly): List<Relation> = assembly.relations.fold(assembly.relations) { kept, relation ->
        val without = kept - relation
        if (relax(assembly.copy(relations = without), assembly.placements, emptyList()).residual > tolerance) without else kept
    }

    private companion object {
        const val AXES = 3
        const val VARIABLES_PER_PART = 2 * AXES
        const val MAX_ITERATIONS = 200
        const val INITIAL_DAMPING = 1e-3
        const val MIN_DAMPING = 1e-12
        const val DAMPING_DOWN = 3.0
        const val DAMPING_UP = 4.0
        const val DIFFERENCE = 1e-7
        const val STEP_FLOOR = 1e-15
        const val RELAXED_WEIGHT = 1e-3
        const val MOTION_TOLERANCE = 1e-9
    }
}
