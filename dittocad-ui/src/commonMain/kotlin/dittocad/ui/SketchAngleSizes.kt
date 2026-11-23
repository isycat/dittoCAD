package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.evaluation.AngleArms
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.angleArms
import dittocad.model.evaluation.lifted
import dittocad.viewport.Annotation

/** The two ends of [line] as solved; null where either is not there. */
internal fun endsOf(line: SketchCurve.Line, solved: SolvedSketch): Pair<Vec2, Vec2>? =
    solved.geometry.points[line.start]?.let { a -> solved.geometry.points[line.end]?.let { b -> a to b } }

/** The arms of the angle between lines [a] and [b] as solved, as [angleArms] finds them; null where either is not there. */
internal fun armsOf(a: SketchCurve.Line, b: SketchCurve.Line, solved: SolvedSketch): AngleArms? {
    val (a0, a1) = endsOf(a, solved) ?: return null
    val (b0, b1) = endsOf(b, solved) ?: return null
    return angleArms(a0, a1, b0, b1)
}

/** The lines of [angle] in [sketch]; null where either is gone or is not a line. */
private fun linesOf(angle: SketchConstraint.Angle, sketch: SketchDefinition): Pair<SketchCurve.Line, SketchCurve.Line>? {
    fun line(id: dittocad.model.document.SketchCurveId) = sketch.curves.firstOrNull { it.id == id } as? SketchCurve.Line
    return line(angle.a)?.let { a -> line(angle.b)?.let { b -> a to b } }
}

/** Where the lines of [angle] meet, as solved; null where they are parallel or not there. */
internal fun angleVertex(angle: SketchConstraint.Angle, sketch: SketchDefinition, solved: SolvedSketch): Vec2? =
    linesOf(angle, sketch)?.let { (a, b) -> armsOf(a, b, solved) }?.vertex

/**
 * An angle between two lines, reading [text]: an arc from where their lines meet, between their arms, reaching
 * [ARC_REACH] of the way to the nearer of their far ends, or, dragged, as far as its text was put, the text there;
 * between parallel lines, its text halfway between their middles.
 */
internal fun angleOf(angle: SketchConstraint.Angle, sketch: SketchDefinition, solved: SolvedSketch, text: String): Annotation? {
    val (a, b) = linesOf(angle, sketch) ?: return null
    val ends = (endsOf(a, solved) ?: return null).toList() + (endsOf(b, solved) ?: return null).toList()
    val arms = angleArms(ends[0], ends[1], ends[2], ends[3]) ?: return null
    val frame = solved.frame
    return when (val vertex = arms.vertex) {
        null -> Annotation.Note(lifted(frame, ends.reduce(Vec2::plus) * (1.0 / ends.size)), text)
        else -> {
            val far =
                minOf(
                    maxOf(ends[0].distanceTo(vertex), ends[1].distanceTo(vertex)),
                    maxOf(ends[2].distanceTo(vertex), ends[3].distanceTo(vertex)),
                )
            val put = angle.shownAt?.let { Vec2(it.x, it.y) }?.takeIf { it.length > 0.0 }
            val at = lifted(frame, vertex)
            val (first, second) = (lifted(frame, vertex + arms.first) - at) to (lifted(frame, vertex + arms.second) - at)
            Annotation.Angle(at, first, second, put?.length ?: (far * ARC_REACH), text, put?.let { lifted(frame, vertex + it) })
        }
    }
}

/**
 * A circular pattern's angle, about its centre from the first point it copies to that point's first copy, a step round,
 * reading [text]; drawn where it was dragged to, else at the point's distance from the centre.
 */
internal fun patternAngleOf(pattern: SketchConstraint.CircularPattern, solved: SolvedSketch, text: String): Annotation? {
    val centre = solved.geometry.points[pattern.centre] ?: return null
    val first = firstCopyOf(pattern, solved.geometry.points)?.takeIf { it.from != centre } ?: return null
    val (from, to) = (first.from - centre) to (first.to - centre)
    val towards = turned(from, turnBetween(from, to) / first.number)
    val frame = solved.frame
    val at = lifted(frame, centre)
    val put = pattern.shownAt?.let { Vec2(it.x, it.y) }?.takeIf { it.length > 0.0 }
    return Annotation.Angle(
        at,
        lifted(frame, centre + from) - at,
        lifted(frame, centre + towards) - at,
        put?.length ?: (from.length * ARC_REACH),
        text,
        put?.let { lifted(frame, centre + it) },
    )
}

// An angle's arc reaches this share of the way from where its lines meet to the nearer of their far ends.
private const val ARC_REACH = 0.4
