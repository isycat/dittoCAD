package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.SolvedSketch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sin
import kotlin.math.tan

internal class CornerLine(val line: SketchCurve.Line, private val a: Vec2, private val b: Vec2, private val clicked: Vec2? = null) {
    val way = b - a

    fun meeting(other: CornerLine): FilletCorner? {
        val det = way cross other.way
        if (det == 0.0) return null
        val at = when {
            a == other.a || a == other.b -> a
            b == other.a || b == other.b -> b
            else -> a + way * (((other.a - a) cross other.way) / det)
        }
        val first = side(at)
        val second = other.side(at)
        val angle = atan2(abs(first.towards cross second.towards), first.towards dot second.towards)
        return FilletCorner(first, second, at, angle).takeIf { angle > STRAIGHT_ENOUGH && angle < PI_LESS }
    }

    private fun side(at: Vec2): CornerSide {
        val from = (a - at) dot way
        val to = (b - at) dot way
        // At a crossing the click names the half to keep. Beyond an end the whole line runs on.
        val keepStart = when {
            from >= 0.0 -> false
            to <= 0.0 -> true
            clicked != null -> ((clicked - at) dot way) < 0.0
            else -> -from > to
        }
        return if (keepStart) CornerSide(line, line.end, a - at) else CornerSide(line, line.start, b - at)
    }
}

internal fun SketchDefinition.cornerLine(solved: SolvedSketch, id: SketchCurveId, clicked: Vec2? = null): CornerLine? {
    val line = curvesById[id] as? SketchCurve.Line ?: return null
    if (line.points.any { pointsById[it]?.free == true }) return null
    val points = solved.geometry.points
    val a = points[line.start] ?: return null
    return points[line.end]?.let { CornerLine(line, a, it, clicked) }
}

internal class CornerSide(val line: SketchCurve.Line, val replaced: SketchPointId, val towards: Vec2) {
    val unit = towards * (1 / towards.length)
}

internal class FilletCorner(val first: CornerSide, val second: CornerSide, val at: Vec2, val angle: Double) {
    val pair = setOf(first.line.id, second.line.id)
    val shared = first.replaced.takeIf { it == second.replaced }

    fun starting(tool: SketchTool): Double {
        val run = minOf(first.towards.length, second.towards.length) / QUARTER
        return if (tool == SketchTool.FILLET) run * tan(angle / 2) else run
    }

    fun cut(tool: SketchTool, size: Double): CornerCut? {
        val round = tool == SketchTool.FILLET
        val along = if (round) size / tan(angle / 2) else size
        if (along <= 0 || along >= first.towards.length || along >= second.towards.length) return null
        val sum = first.unit + second.unit
        val centre = if (round) at + sum * (size / (sum.length * sin(angle / 2))) else null
        return CornerCut(this, at + first.unit * along, at + second.unit * along, centre, size)
    }

    companion object {
        fun at(sketch: SketchDefinition, solved: SolvedSketch, point: SketchPointId): FilletCorner? {
            val lines = sketch.linesAt[point]?.takeIf { it.size == 2 } ?: return null
            val first = sketch.cornerLine(solved, lines.first().id) ?: return null
            return sketch.cornerLine(solved, lines.last().id)?.let(first::meeting)
        }
    }
}

internal class CornerCut(val corner: FilletCorner, val a: Vec2, val b: Vec2, val centre: Vec2?, val size: Double) {
    val forward = centre == null || ((a - centre) cross (b - centre)) > 0
    val run by lazy {
        when {
            centre == null -> listOf(a, b)
            forward -> arcPoints(centre, a, b, size)
            else -> arcPoints(centre, b, a, size)
        }
    }
}

// A corner whose lines turn by less than this, or lie all but in one line, has nothing to round.
private const val STRAIGHT_ENOUGH = 1e-6
private const val PI_LESS = kotlin.math.PI - 1e-6
private const val QUARTER = 4.0

/** Why a click with the fillet or the chamfer [tool] at [at] made nothing, and what to do instead. */
fun noCorner(at: Vec3, tool: SketchTool) = Problem(
    if (tool == SketchTool.FILLET) Language.spoken.aFilletRoundsACornerWhere() else Language.spoken.aChamferCutsACornerWhere(),
    at = listOf(at),
    remedy = Language.spoken.clickThePointWhereTwoLines(),
)
