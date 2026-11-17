package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.kernel.math.Vec2
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.evaluateExpression
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * What a pattern in a sketch copies, and how: [curves] in a row, along the construction line [along] or along X, or,
 * with a [centre], round it.
 */
class PatternPicks(val curves: List<SketchCurve>, val along: SketchCurve.Line? = null, val centre: SketchPointId? = null)

/**
 * The linear pattern [picked] asks for in [sketch]: the lines, circles and arcs picked, in a row along X, or along the
 * construction line picked last with them; null where none is picked.
 */
fun linearPatternOf(sketch: SketchDefinition, picked: List<SketchItem>): PatternPicks? {
    val curves = pickedCurves(sketch, picked)
    val along = (curves.lastOrNull() as? SketchCurve.Line)?.takeIf { it.construction && curves.size > 1 }
    val copied = if (along != null) curves.dropLast(1) else curves
    return PatternPicks(copied, along = along).takeIf { copied.isNotEmpty() }
}

/**
 * The circular pattern [picked] asks for in [sketch]: the lines, circles and arcs picked, round the point picked with
 * them that is none of theirs, or round the origin; null where no curve is picked.
 */
fun circularPatternOf(sketch: SketchDefinition, picked: List<SketchItem>): PatternPicks? {
    val curves = pickedCurves(sketch, picked).takeIf { it.isNotEmpty() } ?: return null
    val theirs = curves.flatMap(SketchCurve::points).toSet()
    val centre = picked.filterIsInstance<SketchItem.Point>().lastOrNull { it.id !in theirs }?.id ?: SketchPointId.ORIGIN
    return PatternPicks(curves, centre = centre)
}

private fun pickedCurves(sketch: SketchDefinition, picked: List<SketchItem>): List<SketchCurve> =
    picked.filterIsInstance<SketchItem.Curve>().mapNotNull { item -> sketch.curves.firstOrNull { it.id == item.id } }.filter {
        it is SketchCurve.Line || it is SketchCurve.Circle || it is SketchCurve.Arc
    }

/**
 * [this] sketch with [picks] patterned, as [solved] has them: [count] in all, the curves picked the first, each copy a
 * curve through new points, held by one pattern constraint a step on from them, a circle's or an arc's copy as round
 * as it. A linear pattern starts its copies half as far again apart as the curves reach along it; a circular one goes
 * once round. Returns the sketch and the pattern's place among its constraints.
 */
fun SketchDefinition.patterned(solved: SolvedSketch, picks: PatternPicks, count: Int = STARTING_COUNT): Pair<SketchDefinition, Int> {
    val points = solved.geometry.points
    val copied = picks.curves.flatMap(SketchCurve::points).distinct().filter { it != picks.centre && it in points }
    val spacing = spacingOf(picks, solved)
    val turn = 2 * PI / count
    val pattern = when (val centre = picks.centre) {
        null -> SketchConstraint.LinearPattern(copied, emptyList(), startingSize(spacing), picks.along?.id)
        else -> SketchConstraint.CircularPattern(copied, emptyList(), centre, startingAngle(turn))
    }
    val withPattern = constrained(pattern)
    val index = withPattern.constraints.lastIndex
    val amount = if (picks.centre == null) spacing else turn
    return withPattern.withCopies(index, solved, Copying(picks.curves, picks.curves, amount), count - 1) to index
}

/**
 * [this] sketch with its pattern at [index] [count] in all: copies made of the curves of its first copy, or taken away
 * from its last, each with the points and curves it alone has; and its step [value] where one is given. Unchanged where
 * the constraint there is no pattern, or [count] is less than two.
 */
fun SketchDefinition.repatterned(index: Int, solved: SolvedSketch, count: Int, value: Pair<String, Double>? = null): SketchDefinition {
    val pattern = constraints.getOrNull(index)?.takeIf { count >= 2 } ?: return this
    val copies = copiesOf(pattern) ?: return this
    val valued = value?.let { (written, _) ->
        copy(constraints = constraints.mapIndexed { at, old -> if (at == index) resized(old, written) else old })
    } ?: this
    val wanted = count - 1
    return when {
        wanted > copies.size -> {
            val first = copies.firstOrNull { it.isNotEmpty() } ?: return valued
            val template = curves.filter { curve -> curve.points.all { it in first || it == centreOf(pattern) } }
            val back = first.zip(pointsOf(pattern)).toMap()
            val copying = Copying(template.map { it.through { point -> back[point] ?: point } }, template, value?.second)
            valued.withCopies(index, solved, copying, wanted - copies.size)
        }
        wanted < copies.size -> {
            val gone = copies.drop(wanted).flatten().filter { point -> copies.take(wanted).none { point in it } }
            valued.withPatternCopies(index, copies.take(wanted)).without(gone.map(SketchItem::Point))
        }
        else -> valued
    }
}

/** How many a pattern makes in all, the curves it copies counted; null where [constraint] is no pattern. */
fun patternCount(constraint: SketchConstraint): Int? = copiesOf(constraint)?.let { it.size + 1 }

/**
 * What copies of a pattern are made of: [curves] through the points copied, each copy as round as the curve of [rounds]
 * at its place, stepped on by [amount], the spacing or turn, where it is known.
 */
private class Copying(val curves: List<SketchCurve>, val rounds: List<SketchCurve>, val amount: Double?)

/**
 * [this] sketch with [more] copies added after the copies its pattern at [index] has, as [copying] makes them, each
 * through points placed where [solved] puts the points copied, stepped on.
 */
private fun SketchDefinition.withCopies(index: Int, solved: SolvedSketch, copying: Copying, more: Int): SketchDefinition {
    val pattern = constraints[index]
    val copied = pointsOf(pattern)
    val had = copiesOf(pattern).orEmpty()
    val at = solved.geometry.points
    val step = stepOf(pattern, solved, copying.amount) ?: return this
    return (had.size + 1..had.size + more).fold(this) { sketch, n ->
        val (withPoints, made) = copied.fold(sketch to emptyMap<SketchPointId, SketchPointId>()) { (next, map), point ->
            val there = step(at.getValue(point), n)
            next.addingPoint(there.x, there.y).let { (added, id) -> added to map + (point to id) }
        }
        val withCurves = copying.curves.zip(copying.rounds).fold(withPoints) { next, (curve, round) ->
            next.addingCurve { id -> curve.through(id) { made[it] ?: it } }.let { (added, id) ->
                if (curve is SketchCurve.Line) added else added.constrained(SketchConstraint.Equal(round.id, id))
            }
        }
        val now = copiesOf(withCurves.constraints[index]).orEmpty()
        withCurves.withPatternCopies(index, now + listOf(copied.map(made::getValue)))
    }
}

/**
 * Where a pattern puts the n-th copy of a point at a place: [amount] its spacing or turn, where it is known, else as
 * [solved] has its first copy; null where it has none to go by.
 */
private fun SketchDefinition.stepOf(pattern: SketchConstraint, solved: SolvedSketch, amount: Double?): ((Vec2, Int) -> Vec2)? {
    val at = solved.geometry.points
    val first = firstCopyOf(pattern, at)
    return when (pattern) {
        is SketchConstraint.LinearPattern -> {
            val way = wayOf(pattern.along?.let { id -> curves.firstOrNull { it.id == id } as? SketchCurve.Line }, at)
            (amount ?: first?.let { ((it.to - it.from) dot way) / it.number })?.let { spacing ->
                { point: Vec2, n: Int -> point + way * (spacing * n) }
            }
        }
        is SketchConstraint.CircularPattern -> at[pattern.centre]?.let { centre ->
            (amount ?: first?.let { turnBetween(it.from - centre, it.to - centre) / it.number })?.let { turn ->
                { point: Vec2, n: Int -> turned(point - centre, turn * n) + centre }
            }
        }
        else -> null
    }
}

/** The way a linear pattern along [line] runs, as [at] has its ends: along X without one, or one of no length. */
private fun wayOf(line: SketchCurve.Line?, at: Map<SketchPointId, Vec2>): Vec2 =
    line?.let { at[it.end]?.let { end -> at[it.start]?.let { start -> end - start } } }?.takeIf { it.length > 0.0 }
        ?.let { it * (1 / it.length) } ?: Vec2(1.0, 0.0)

/** A pattern's first point copied, and that point's first copy, the [number]-th. */
internal class FirstCopy(val from: Vec2, val to: Vec2, val number: Int)

/** A pattern's first copy of its first point, where [points] has both; null where [constraint] is no pattern, or has none. */
internal fun firstCopyOf(constraint: SketchConstraint, points: Map<SketchPointId, Vec2>): FirstCopy? {
    val copies = copiesOf(constraint).orEmpty()
    val first = copies.indexOfFirst { it.isNotEmpty() }
    val from = pointsOf(constraint).firstOrNull()?.let(points::get)
    val to = copies.getOrNull(first)?.firstOrNull()?.let(points::get)
    return if (from != null && to != null) FirstCopy(from, to, first + 1) else null
}

/** The turn anticlockwise from [a] to [b], from none up to a whole turn. */
internal fun turnBetween(a: Vec2, b: Vec2): Double = atan2(a.x * b.y - a.y * b.x, a dot b).let { if (it < 0) it + 2 * PI else it }

/** [v] turned [turn] radians anticlockwise. */
internal fun turned(v: Vec2, turn: Double) = Vec2(cos(turn) * v.x - sin(turn) * v.y, sin(turn) * v.x + cos(turn) * v.y)

/** How far apart a new linear pattern's copies start: half as far again as the curves reach along it. */
private fun spacingOf(picks: PatternPicks, solved: SolvedSketch): Double {
    val at = solved.geometry.points
    val way = wayOf(picks.along, at)
    val reach = picks.curves.flatMap { curve ->
        val radius = solved.geometry.radii[curve.id] ?: 0.0
        curve.points.mapNotNull(at::get).flatMap { listOf((it dot way) - radius, (it dot way) + radius) }
    }
    val across = (reach.maxOrNull() ?: 0.0) - (reach.minOrNull() ?: 0.0)
    return max(across, 1.0) * SPACED
}

private fun copiesOf(constraint: SketchConstraint): List<List<SketchPointId>>? = when (constraint) {
    is SketchConstraint.LinearPattern -> constraint.copies
    is SketchConstraint.CircularPattern -> constraint.copies
    else -> null
}

private fun pointsOf(constraint: SketchConstraint): List<SketchPointId> = when (constraint) {
    is SketchConstraint.LinearPattern -> constraint.points
    is SketchConstraint.CircularPattern -> constraint.points
    else -> emptyList()
}

private fun centreOf(constraint: SketchConstraint): SketchPointId? = (constraint as? SketchConstraint.CircularPattern)?.centre

private fun SketchDefinition.withPatternCopies(index: Int, copies: List<List<SketchPointId>>): SketchDefinition = copy(
    constraints = constraints.mapIndexed { at, constraint ->
        when {
            at != index -> constraint
            constraint is SketchConstraint.LinearPattern -> constraint.copy(copies = copies)
            constraint is SketchConstraint.CircularPattern -> constraint.copy(copies = copies)
            else -> constraint
        }
    },
)

/**
 * [constraint] once the points not in [known] are gone: a pattern without the points it copies that went, and with a
 * copy that lost one of its points left empty, which unlinks the rest of it and keeps the step of the copies after it;
 * any other constraint as it is.
 */
fun keptOfPattern(constraint: SketchConstraint, known: Set<SketchPointId>): SketchConstraint {
    val points = pointsOf(constraint)
    val copies = copiesOf(constraint) ?: return constraint
    val columns = points.indices.filter { points[it] in known }
    val kept = copies.map { copy -> if (copy.isNotEmpty() && copy.all { it in known }) columns.map(copy::get) else emptyList() }
    val left = columns.map(points::get)
    return when (constraint) {
        is SketchConstraint.LinearPattern -> constraint.copy(points = left, copies = kept)
        is SketchConstraint.CircularPattern -> constraint.copy(points = left, copies = kept)
        else -> constraint
    }
}

// A pattern starts with this many in all, the curves picked one of them; a linear one's copies this far apart, as a
// share of how far the curves reach along it.
private const val STARTING_COUNT = 3
private const val SPACED = 1.5
