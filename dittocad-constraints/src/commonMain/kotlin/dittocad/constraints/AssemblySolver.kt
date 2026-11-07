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
    data class Conflict(
        override val placements: Map<PartId, Transform>,
        val conflicting: List<Relation>,
        val residual: Double,
    ) : Placement
}

/**
 * Places parts so their relations hold, by Levenberg–Marquardt on rigid placements: each free part moves by a small
 * rotation about its own origin and a translation, applied and re-linearised after every accepted step. The rank of
 * the relations' Jacobian at the solution gives the remaining freedom and the directions it allows.
 */
class AssemblySolver(private val tolerance: Double = 1e-9) {
    fun place(assembly: Assembly): Placement {
        val solved = relax(assembly, assembly.placements, emptyList())
        if (solved.residual > tolerance) {
            return Placement.Conflict(solved.placements, conflictingSet(assembly), solved.residual)
        }
        return analyse(assembly, solved.placements)
    }

    /**
     * Moves the point [grabbed] of [part], in the part's coordinates, as near [target] as the relations allow, then
     * holds every relation exactly; a limit the motion would pass stops it at the limit.
     */
    fun drag(assembly: Assembly, part: PartId, grabbed: Vec3, target: Vec3): Placement {
        val goal = Goal(part, grabbed, target)
        var placements = relax(assembly, assembly.placements, listOf(goal), RELAXED_WEIGHT).placements
        placements = relax(assembly, placements, emptyList()).placements
        val stops = assembly.limits.mapNotNull { limit -> stopFor(limit, placements) }
        if (stops.isNotEmpty()) {
            val stopped = assembly.copy(relations = assembly.relations + stops)
            placements =
                relax(
                    stopped,
                    relax(stopped, assembly.placements, listOf(goal), RELAXED_WEIGHT).placements,
                    emptyList(),
                ).placements
        }
        return place(assembly.copy(placements = placements))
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
                listOf(Relation.Distance(a, b, a.placed(at(a)).position.distanceTo(b.placed(at(b)).position)))
            else -> emptyList()
        }
    }

    private class Goal(val part: PartId, val grabbed: Vec3, val target: Vec3)

    private class Relaxed(val placements: Map<PartId, Transform>, val residual: Double)

    private fun relax(
        assembly: Assembly,
        start: Map<PartId, Transform>,
        goals: List<Goal>,
        goalWeight: Double = 1.0,
    ): Relaxed {
        val free = start.keys.filterNot { it in assembly.grounded }.sortedBy { it.value }
        var placements = start
        var damping = INITIAL_DAMPING
        var current = residuals(assembly, placements, goals, goalWeight)
        repeat(MAX_ITERATIONS) {
            val settled = goals.isEmpty() && norm(current.relations) <= tolerance
            if (settled) return Relaxed(placements, norm(current.relations))
            val jacobian = jacobian(assembly, placements, free, goals, goalWeight)
            val step = dampedStep(jacobian, current.all, damping)
            if (norm(step) < STEP_FLOOR) return Relaxed(placements, norm(current.relations))
            val trial = moved(placements, free, step)
            val next = residuals(assembly, trial, goals, goalWeight)
            if (norm(next.all) < norm(current.all)) {
                placements = trial
                current = next
                damping = maxOf(damping / DAMPING_DOWN, MIN_DAMPING)
            } else {
                damping *= DAMPING_UP
            }
        }
        return Relaxed(placements, norm(current.relations))
    }

    private class Residuals(val relations: DoubleArray, val all: DoubleArray)

    private fun residuals(
        assembly: Assembly,
        placements: Map<PartId, Transform>,
        goals: List<Goal>,
        goalWeight: Double,
    ): Residuals {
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
        val base = residuals(assembly, placements, goals, goalWeight).all
        val matrix = Matrix(base.size, free.size * VARIABLES_PER_PART)
        for (column in 0 until matrix.columns) {
            val plus = DoubleArray(matrix.columns).also { it[column] = DIFFERENCE }
            val minus = DoubleArray(matrix.columns).also { it[column] = -DIFFERENCE }
            val forward = residuals(assembly, moved(placements, free, plus), goals, goalWeight).all
            val backward = residuals(assembly, moved(placements, free, minus), goals, goalWeight).all
            for (row in base.indices) matrix[row, column] = (forward[row] - backward[row]) / (2 * DIFFERENCE)
        }
        return matrix
    }

    /** Applies a small rotation about each free part's origin and a translation, three of each per part. */
    private fun moved(
        placements: Map<PartId, Transform>,
        free: List<PartId>,
        step: DoubleArray,
    ): Map<PartId, Transform> {
        val result = placements.toMutableMap()
        free.forEachIndexed { index, part ->
            val at = index * VARIABLES_PER_PART
            val spin = Vec3(step[at], step[at + 1], step[at + 2])
            val shift = Vec3(step[at + 3], step[at + 4], step[at + 5])
            val transform = placements.getValue(part)
            val rotated = if (spin ==
                Vec3.ZERO
            ) {
                transform
            } else {
                Transform.rotation(spin, spin.length, transform.translation).after(transform)
            }
            result[part] = Transform.translation(shift).after(rotated)
        }
        return result
    }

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
            is Relation.Distance -> listOf(
                relation.a.placed(at(relation.a)).position.distanceTo(relation.b.placed(at(relation.b)).position) -
                    relation.distance,
            )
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
        var row = 0
        val redundant = assembly.relations.filter { relation ->
            val rows = residualsOf(relation, placements).size
            val adds = (row until row + rows).any { it in independent }
            row += rows
            !adds
        }
        val motions = nullSpace(jacobian).groupBy { vector ->
            free[
                vector.indices.maxBy { abs(vector[it]) } /
                    VARIABLES_PER_PART,
            ]
        }
            .mapValues { (part, vectors) ->
                vectors.map { motionOf(it, free.indexOf(part), placements.getValue(part)) }
            }
        return Placement.Solved(placements, freedom, motions, redundant)
    }

    /** The motion a null-space direction gives one part: a translation, or a rotation about a line. */
    private fun motionOf(vector: DoubleArray, index: Int, placement: Transform): Motion {
        val at = index * VARIABLES_PER_PART
        val spin = Vec3(vector[at], vector[at + 1], vector[at + 2])
        val shift = Vec3(vector[at + 3], vector[at + 4], vector[at + 5])
        if (spin.length < MOTION_TOLERANCE) return Motion.Translation(shift.normalized())
        val axis = spin.normalized()
        val point = placement.translation + (spin cross shift) / (spin dot spin)
        return Motion.Rotation(axis, point)
    }

    /** A smallest set of relations that cannot all hold: remove each one in turn and keep it only if dropping it resolves the conflict. */
    private fun conflictingSet(assembly: Assembly): List<Relation> {
        var kept = assembly.relations
        for (relation in assembly.relations) {
            val without = kept - relation
            if (relax(assembly.copy(relations = without), assembly.placements, emptyList()).residual >
                tolerance
            ) {
                kept = without
            }
        }
        return kept
    }

    private companion object {
        const val VARIABLES_PER_PART = 6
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
