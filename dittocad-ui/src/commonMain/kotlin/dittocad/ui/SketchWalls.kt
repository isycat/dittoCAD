package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.EquationCurve
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SketchGeometry
import dittocad.model.evaluation.SketchSetupFailure
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.solveSketch
import dittocad.model.evaluation.swept
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The handles of the walls an extrusion sweeps from [sketch]'s regions [regions] (all where null), as [solved] has them,
 * each drawn [halfway] up the sweep: a straight wall's along its way out of the region, a round one's out from its
 * axis, on the side [seen] gives for each view where it is a whole circle ([Handle.turning]). Dragging one changes what in the sketch places that wall, the
 * least of the sketch's sizes that moves it alone, else the curve itself where it is free to move, so the sketch and
 * everything made from it follow; one its constraints hold says so.
 */
internal fun wallHandles(
    sketch: SketchedProfile,
    solved: SolvedSketch,
    regions: List<String>?,
    halfway: Vec3,
    seen: (right: Vec3, up: Vec3) -> Vec3,
): List<Handle> {
    val walls = KeptWalls.of(sketch.definition, solved, regions)
    if (walls.isEmpty()) return emptyList()
    val placed = walls.map { it.placed(solved.geometry) }
    val moves = WALL_MOVES.of(sketch, solved, placed)
    val counts = HashMap<String, Int>()
    return placed.mapIndexed { index, wall ->
        val kind = wall.kind
        val number = (counts[kind] ?: 0) + 1
        counts[kind] = number
        wall.handle("$kind side $number", solved.frame, halfway, moves[index], seen)
    }
}

/** A sketch an extrusion sweeps: [feature] and its [definition], solved with [parameters]. */
internal class SketchedProfile(
    val feature: FeatureId,
    val definition: SketchDefinition,
    val parameters: Map<String, Quantity>,
    /** The names of [parameters] that are locked, which a wall dragged never changes. */
    val locked: Set<String> = emptySet(),
)

/** A wall: the [curve] it is swept from. */
private sealed interface Wall {
    val curve: SketchCurve

    /** The wall placed as [geometry] solves it. */
    fun placed(geometry: SketchGeometry): PlacedWall
}

/** A straight wall from a line, the way [out] of the regions, at [middle], the middle of its longest piece. */
private class StraightWall(override val curve: SketchCurve.Line, val out: Vec2, val middle: Vec2) : Wall {
    override fun placed(geometry: SketchGeometry) = PlacedWall(curve, middle, out, null)
}

/** A round wall from a circle or an arc, its handle at [at] on the arc, or, where null, on a whole circle's seen side. */
private class RoundWall(override val curve: SketchCurve, val at: Vec2?) : Wall {
    override fun placed(geometry: SketchGeometry): PlacedWall {
        val centre = geometry.points.getValue(checkNotNull(curve.centre))
        val radius = geometry.radii.getValue(curve.id)
        val on = at ?: (centre + ANY_SIDE * radius)
        return PlacedWall(curve, on, unit(on - centre), centre, radius.takeIf { at == null })
    }
}

/**
 * A wall where it stands: its handle [at], moving [out]; a round one about [centre]. A whole circle's, [whole] its
 * radius, has no side of its own: its handle stands on the side the view sees, and it stands out by its radius alone,
 * as its handle's length is read, from its axis, whichever side that is.
 */
private class PlacedWall(val curve: SketchCurve, val at: Vec2, val out: Vec2, val centre: Vec2?, val whole: Double? = null) {
    val kind: String get() = when (curve) {
        is SketchCurve.Line -> Language.spoken.line()
        is SketchCurve.Circle -> Language.spoken.circle()
        is SketchCurve.Arc -> Language.spoken.arc()
        is EquationCurve -> Language.spoken.curve()
        is SketchCurve.Spline -> Language.spoken.spline()
    }

    /** How far the wall stands out as [geometry] solves the sketch, measured where it stands now. */
    fun standing(geometry: SketchGeometry): Double? = when (val curve = curve) {
        is SketchCurve.Line -> geometry.points[curve.start]?.let { a -> geometry.points[curve.end]?.let { b -> ((a + b) * HALF) dot out } }
        else -> geometry.radii[curve.id]?.let { r -> if (whole != null) r else roundStanding(geometry, r) }
    }

    private fun roundStanding(geometry: SketchGeometry, radius: Double): Double? =
        curve.centre?.let(geometry.points::get)?.let { c -> (c dot out) + radius }

    /** Its handle, named [name], drawn [halfway] up the sweep of [frame]'s plane; a whole circle's on the side [seen]. */
    fun handle(name: String, frame: Frame, halfway: Vec3, moves: WallMove, seen: (Vec3, Vec3) -> Vec3): Handle {
        val axis = centre?.let { frame.toWorld(Vec3(it.x, it.y, 0.0)) to frame.z }
        val turning = whole?.let { radius ->
            Turning(checkNotNull(axis).first + halfway, radius, { right, up ->
                val way = frame.toLocal(frame.origin + seen(right, up)).let { unit(Vec2(it.x, it.y)) }
                frame.x * way.x + frame.y * way.y
            })
        }
        val (at3, direction) = turning?.placed(HandleSight.NONE)
            ?: (frame.toWorld(Vec3(at.x, at.y, 0.0)) + halfway to frame.x * out.x + frame.y * out.y)
        return Handle(name, at3, direction, moves.length, moves.moves, axis, free = moves.free, turning = turning)
    }
}

/** What dragging a wall changes, the size it shows, and whether that is a position rather than a size. */
internal class WallMove(val moves: Moves, val length: Double, val free: Boolean)

/**
 * The walls of the last sketch asked about, one entry: a face picked on an extrusion draws its walls' handles again
 * though nothing of the sketch changed, and finding them matches every curve against every piece of the regions (a
 * 727-sided prism's pick made 6 MB of it, PickGarbageTest). The same sketch is the same objects: an edit makes new ones.
 */
private object KeptWalls {
    private class Kept(val sketch: SketchDefinition, val solved: SolvedSketch, val regions: List<String>?, val walls: List<Wall>)

    @Volatile
    private var last: Kept? = null

    fun of(sketch: SketchDefinition, solved: SolvedSketch, regions: List<String>?): List<Wall> {
        last?.takeIf { it.sketch === sketch && it.solved === solved && it.regions == regions }?.let { return it.walls }
        return wallsOf(sketch, solved, regions).also { last = Kept(sketch, solved, regions, it) }
    }
}

/** The walls of [sketch]'s regions named [regions], all where null: each curve one of them is bounded by, outward. */
private fun wallsOf(sketch: SketchDefinition, solved: SolvedSketch, regions: List<String>?): List<Wall> {
    val swept = regionsOf(solved).swept(regions)
    val drawn = sketch.curves.filterNot { it.construction }
    val points = solved.geometry.points
    val radii = solved.geometry.radii
    val pieces = swept.flatMap { region ->
        listOf(region.profile.outer to true) + region.profile.holes.map { it to false }
    }.flatMap { (loop, outer) -> piecesOf(loop, outer) }
    val straights = pieces.filterIsInstance<Piece.Straight>()
    val rounds = pieces.filterIsInstance<Piece.Round>()
    return drawn.mapNotNull { curve ->
        when (curve) {
            is SketchCurve.Line -> {
                val a = points[curve.start] ?: return@mapNotNull null
                val b = points[curve.end] ?: return@mapNotNull null
                val on = straights.filter { onLine(it.from, a, b) && onLine(it.to, a, b) }
                val outs = on.map { it.out }
                // A line with regions swept on both sides of it is inside the extrusion: no wall.
                val out = outs.firstOrNull()?.takeIf { first -> outs.all { (it dot first) > 0 } }
                out?.let { StraightWall(curve, it, on.maxBy { p -> p.from.distanceTo(p.to) }.let { p -> (p.from + p.to) * HALF }) }
            }
            else -> {
                val centre = curve.centre?.let(points::get) ?: return@mapNotNull null
                val radius = radii[curve.id] ?: return@mapNotNull null
                val on = rounds.filter { sameCircle(it, centre, radius) }
                when {
                    on.isEmpty() -> null
                    curve is SketchCurve.Circle && on.any { it.middle == null } -> RoundWall(curve, null)
                    else -> RoundWall(curve, on.mapNotNull { it.middle }.firstOrNull())
                }
            }
        }
    }
}

/** A piece of a region's loop: straight from [Straight.from] to [Straight.to], or round. */
private sealed interface Piece {
    class Straight(val from: Vec2, val to: Vec2, val out: Vec2) : Piece

    /** Round about [centre], [radius] out; [middle] the middle of an arc, null for a whole circle. */
    class Round(val centre: Vec2, val radius: Double, val middle: Vec2?) : Piece

    /** Along a curve a formula draws: a wall no handle moves yet. */
    data object Bend : Piece
}

/**
 * The pieces of [loop], a region's [outer] loop or a hole in it, each straight one with its way out of the region: away
 * from the loop's inside for the outer loop, into it for a hole.
 */
private fun piecesOf(loop: ProfileLoop, outer: Boolean): List<Piece> = when (loop) {
    is ProfileLoop.Round -> listOf(Piece.Round(loop.centre, loop.radius, null))
    is ProfileLoop.Path -> {
        // The loop's inside is on the left of its way round where it turns counterclockwise.
        val outRight = loop.isCounterclockwise == outer
        (listOf(loop.start) + loop.segments.map { it.end }).zip(loop.segments).map { (from, segment) ->
            when (segment) {
                is Segment.LineTo -> {
                    val along = unit(segment.end - from)
                    val right = Vec2(along.y, -along.x)
                    Piece.Straight(from, segment.end, if (outRight) right else right * -1.0)
                }
                is Segment.ArcTo -> Piece.Round(segment.centre, from.distanceTo(segment.centre), middleOf(from, segment))
                is Segment.CurveTo -> Piece.Bend
            }
        }
    }
}

/** The point halfway round [arc] from [from]. */
private fun middleOf(from: Vec2, arc: Segment.ArcTo): Vec2 {
    val (a, b) = listOf(from, arc.end).map { atan2(it.y - arc.centre.y, it.x - arc.centre.x) }
    val turn = ((b - a) % FULL + FULL) % FULL
    val half = if (arc.counterclockwise) turn / 2 else (turn - FULL) / 2
    val radius = from.distanceTo(arc.centre)
    return arc.centre + Vec2(cos(a + half), sin(a + half)) * radius
}

private fun onLine(point: Vec2, a: Vec2, b: Vec2): Boolean =
    abs((b - a) cross (point - a)) <= Tolerance.DEFAULT.linear * maxOf(1.0, a.distanceTo(b) * maxOf(1.0, point.distanceTo(a)))

private fun sameCircle(piece: Piece.Round, centre: Vec2, radius: Double): Boolean =
    piece.centre.distanceTo(centre) <= Tolerance.DEFAULT.linear * maxOf(1.0, radius) &&
        abs(piece.radius - radius) <= Tolerance.DEFAULT.linear * maxOf(1.0, radius)

private fun Vec2.length() = sqrt(this dot this)

// Where a whole circle's wall is placed before a view is asked; no measure of it reads it.
private val ANY_SIDE = Vec2(1.0, 0.0)

private fun unit(v: Vec2): Vec2 = v.length().let { if (it == 0.0) v else v * (1.0 / it) }

/**
 * What can be changed in a sketch to move its walls: a size of it (or the parameter that gives one), or a curve's own
 * place where it is free: a line's points moved out together, a circle's radius. Each [terms] says, for one step of it,
 * how much each number it writes changes; [weight] how much less it is wanted than a size.
 */
private class Knob(val terms: List<Term>, val weight: Double, val sketch: SketchDefinition, val parameters: Map<String, Quantity>)

/**
 * How a sketch's walls move with its knobs, worked out by solving the sketch once for each knob nudged, and kept for the
 * last sketch asked about, so redrawing its handles solves nothing again.
 */
private class WallMoves {
    private var last: Pair<Any, List<WallMove>>? = null

    fun of(sketch: SketchedProfile, solved: SolvedSketch, walls: List<PlacedWall>): List<WallMove> {
        val key = listOf(sketch.feature, sketch.definition, sketch.parameters, sketch.locked, walls.map { it.curve.id to it.out })
        last?.takeIf { it.first == key }?.let { return it.second }
        val worked = work(sketch, solved, walls)
        last = key to worked
        return worked
    }

    private fun work(sketch: SketchedProfile, solved: SolvedSketch, walls: List<PlacedWall>): List<WallMove> {
        val base = settled(sketch.definition, solved.geometry)
        val now = walls.map { it.standing(solved.geometry) ?: 0.0 }
        val knobs = sizeKnobs(sketch, base) + walls.mapNotNull { freeKnob(sketch, base, solved, it) }
        // How far each wall moves for one step of each knob; a knob the sketch cannot take moves nothing.
        val columns = knobs.map { knob ->
            val geometry = try {
                solveSketch(knob.sketch, knob.parameters).takeIf { it.conflicting.isEmpty() }?.geometry
            } catch (_: SketchSetupFailure) {
                null
            }
            walls.mapIndexed { index, wall -> geometry?.let { wall.standing(it) }?.let { it - now[index] } ?: 0.0 }
        }
        val amounts = leastSquares(columns, knobs.map { it.weight }, walls.size)
        return walls.indices.map { target -> moveFor(target, knobs, columns, amounts[target], sketch.parameters) }
    }

    /** The knobs, as much of each, that move wall [target] out one millimetre and the other walls as little as can be. */
    private fun moveFor(
        target: Int,
        knobs: List<Knob>,
        columns: List<List<Double>>,
        amounts: List<Double>,
        parameters: Map<String, Quantity>,
    ): WallMove {
        val moved = amounts.indices.sumOf { columns[it][target] * amounts[it] }
        if (amounts.isEmpty() || moved < MOVES) return WallMove(Moves.Not(HELD), 0.0, free = true)
        val terms = knobs.indices.filter { abs(amounts[it] / moved) > NEGLIGIBLE }.flatMap { k ->
            knobs[k].terms.map { it.copy(perMillimetre = it.perMillimetre * amounts[k] / moved) }
        }.groupBy { it.number }.map { (number, same) -> Term(number, same.first().value, same.sumOf { it.perMillimetre }) }
        val size = terms.singleOrNull()?.takeIf { abs(it.perMillimetre - 1.0) <= NEGLIGIBLE && it.number.isSize(parameters) }
        return WallMove(Moves.Numbers(terms), size?.value ?: 0.0, free = size == null)
    }
}

private val WALL_MOVES = WallMoves()

/** Whether [this] number is a size, which may not go to nothing, rather than a coordinate. */
private fun Target.isSize(parameters: Map<String, Quantity>): Boolean = when (this) {
    is Target.Of -> inner is Target.SketchSize || inner is Target.SketchRadius
    is Target.Parameter -> parameters[name]?.dimension == Dimension.LENGTH
    else -> false
}

/** [sketch] with its points and radii where [geometry] solved them. */
private fun settled(sketch: SketchDefinition, geometry: SketchGeometry): SketchDefinition = sketch.copy(
    points = sketch.points.map { point -> geometry.points[point.id]?.let { point.copy(x = it.x, y = it.y) } ?: point },
    curves = sketch.curves.map { curve ->
        val radius = geometry.radii[curve.id]
        radius?.let(curve::withRadius) ?: curve
    },
)

/**
 * A knob for each length size of [base] a drag can set: one written as a number, or as the name of a parameter that is
 * not locked.
 */
private fun sizeKnobs(sketch: SketchedProfile, base: SketchDefinition): List<Knob> =
    base.constraints.mapIndexedNotNull { index, constraint ->
        val written = lengthOf(constraint)?.trim() ?: return@mapIndexedNotNull null
        val value = evaluateExpression(written, sketch.parameters).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }?.value
            ?: return@mapIndexedNotNull null
        when {
            written in sketch.locked -> null
            written in sketch.parameters -> Knob(
                listOf(Term(Target.Parameter(written), value, NUDGE)),
                SIZE_WEIGHT,
                base,
                sketch.parameters + (written to Quantity(value + NUDGE, Dimension.LENGTH)),
            )
            evaluateExpression(written, emptyMap()).valueOrNull() != null -> Knob(
                listOf(Term(Target.Of(sketch.feature, Target.SketchSize(index)), value, NUDGE)),
                SIZE_WEIGHT,
                base.copy(
                    constraints = base.constraints.mapIndexed { i, c ->
                        if (i ==
                            index
                        ) {
                            resized(c, millimetres(value + NUDGE))
                        } else {
                            c
                        }
                    },
                ),
                sketch.parameters,
            )
            // A formula moves with what it reads: a drag cannot set it.
            else -> null
        }
    }

/** A knob that moves [wall]'s own curve out, where the sketch leaves it free to move. */
private fun freeKnob(sketch: SketchedProfile, base: SketchDefinition, solved: SolvedSketch, wall: PlacedWall): Knob? =
    when (val curve = wall.curve) {
        is SketchCurve.Line -> {
            val moved = listOf(curve.start, curve.end).distinct().filter { it != SketchPointId.ORIGIN && it in solved.freedom.points }
            moved.takeIf { it.isNotEmpty() }?.let {
                val terms = moved.flatMap { id ->
                    val at = solved.geometry.points.getValue(id)
                    listOf(
                        Term(Target.Of(sketch.feature, Target.SketchPoint(id, 0)), at.x, wall.out.x * NUDGE),
                        Term(Target.Of(sketch.feature, Target.SketchPoint(id, 1)), at.y, wall.out.y * NUDGE),
                    )
                }
                val nudged = base.copy(
                    points = base.points.map { p ->
                        if (p.id in
                            moved
                        ) {
                            p.copy(x = p.x + wall.out.x * NUDGE, y = p.y + wall.out.y * NUDGE)
                        } else {
                            p
                        }
                    },
                )
                Knob(terms, FREE_WEIGHT, nudged, sketch.parameters)
            }
        }
        else -> solved.geometry.radii[curve.id]?.takeIf { curve.id in solved.freedom.curves }?.let { radius ->
            val nudged = base.copy(
                curves = base.curves.map { c ->
                    if (c.id == curve.id) c.withRadius(radius + NUDGE) else c
                },
            )
            Knob(
                listOf(Term(Target.Of(sketch.feature, Target.SketchRadius(curve.id)), radius, NUDGE)),
                FREE_WEIGHT,
                nudged,
                sketch.parameters,
            )
        }
    }

/** The length a sizing constraint holds, as written; null for one that holds no length. */
private fun lengthOf(constraint: SketchConstraint): String? = when (constraint) {
    is SketchConstraint.Distance -> constraint.value
    is SketchConstraint.HorizontalDistance -> constraint.value
    is SketchConstraint.VerticalDistance -> constraint.value
    is SketchConstraint.Radius -> constraint.value
    is SketchConstraint.Offset -> constraint.value
    is SketchConstraint.PointGap -> constraint.value
    is SketchConstraint.CurveGap -> constraint.value
    else -> null
}

private fun millimetres(value: Double) = "$value mm"

/**
 * For each of [walls] walls in turn, the amounts of each knob, whose [columns] say how far each wall moves for one step of
 * it, that move that wall one step and the others none, as near as can be, the knobs [weights] says are less wanted
 * used least. Every wall's equations share one matrix, so it is eliminated once with every wall's right side beside it:
 * a wall at a time, a 727-sided prism's first pick took a quarter of an hour (PickGarbageTest).
 */
private fun leastSquares(columns: List<List<Double>>, weights: List<Double>, walls: Int): List<List<Double>> {
    val n = columns.size
    if (n == 0) return List(walls) { emptyList() }
    val width = n + walls
    val a = normalEquations(columns, weights, walls)
    for (col in 0 until n) {
        val pivot = (col until n).maxBy { abs(a[it][col]) }
        val swap = a[col]
        a[col] = a[pivot]
        a[pivot] = swap
        if (a[col][col] == 0.0) continue
        for (row in 0 until n) {
            if (row == col) continue
            val factor = a[row][col] / a[col][col]
            if (factor == 0.0) continue
            for (k in col until width) a[row][k] -= factor * a[col][k]
        }
    }
    return (0 until walls).map { wall -> (0 until n).map { if (a[it][it] == 0.0) 0.0 else a[it][n + wall] / a[it][it] } }
}

/** The normal equations of the weighted least squares, every wall's right side beside them, to be eliminated with partial pivoting. */
private fun normalEquations(columns: List<List<Double>>, weights: List<Double>, walls: Int): Array<DoubleArray> {
    val n = columns.size
    val a = Array(n) { i -> DoubleArray(n + walls).also { it[i] = weights[i] } }
    // Most knobs move a few walls: each wall adds to the knobs that move it alone.
    for (wall in 0 until walls) {
        val moving = (0 until n).filter { columns[it][wall] != 0.0 }
        for (i in moving) for (j in moving) a[i][j] += columns[i][wall] * columns[j][wall]
    }
    for (i in 0 until n) for (wall in 0 until walls) a[i][n + wall] = columns[i][wall]
    return a
}

// A knob is nudged one millimetre to see what it moves. A size is wanted far before a curve moved by hand; a wall that
// moves less than half its step for the best of them is held. Shares this small of a step are left out.
private const val NUDGE = 1.0
private const val SIZE_WEIGHT = 1e-6
private const val FREE_WEIGHT = 1e-3
private const val MOVES = 0.5
private const val NEGLIGIBLE = 1e-6
private const val HALF = 0.5
private const val FULL = 2 * PI
private val HELD: String get() = Language.spoken.theSketchSConstraintsHoldIt()
