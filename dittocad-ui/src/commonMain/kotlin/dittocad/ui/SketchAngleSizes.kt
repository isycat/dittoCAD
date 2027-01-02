package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.evaluation.AngleArms
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.angleArms
import dittocad.model.evaluation.evaluateExpression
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
    fun line(id: dittocad.model.document.SketchCurveId) = sketch.curvesById[id] as? SketchCurve.Line
    return line(angle.a)?.let { a -> line(angle.b)?.let { b -> a to b } }
}

/** Where the lines of [angle] meet, as solved; null where they are parallel or not there. */
internal fun angleVertex(angle: SketchConstraint.Angle, sketch: SketchDefinition, solved: SolvedSketch): Vec2? {
    val (a, b) = linesOf(angle, sketch) ?: return null
    if (listOf(a.start, a.end, b.start, b.end).none { sketch.pointsById[it]?.free == true }) return armsOf(a, b, solved)?.vertex
    // Between lines in space, where they meet there, seen square onto the plane: a size dragged is put off from it so.
    return spaceVertex(a, b, solved)?.let { solved.frame.toLocal(it) }?.let { Vec2(it.x, it.y) }
}

internal class AngleSector(val firstBack: Boolean, val secondBack: Boolean, val reflex: Boolean) {
    private val total = when {
        reflex -> "360°"
        firstBack != secondBack -> "180°"
        else -> null
    }

    fun converted(value: String): String = total?.let { "$it - ($value)" } ?: value

    fun displayed(value: String): String {
        val written = converted(value)
        if (total == null || !isPlainAsShown(value)) return written
        return evaluateExpression(written, emptyMap()).valueOrNull()?.let { startingAngle(it.value) } ?: written
    }
}

private val inside = AngleSector(firstBack = false, secondBack = false, reflex = false)

private fun sector(arms: AngleArms, put: Vec2?, corner: Boolean): AngleSector {
    if (put == null || arms.vertex == null) return inside
    val first = (put cross arms.second) * arms.turn < 0
    val second = (arms.first cross put) * arms.turn < 0
    return if (corner) AngleSector(firstBack = false, secondBack = false, reflex = first || second) else AngleSector(first, second, false)
}

internal fun sectorOf(constraint: SketchConstraint, sketch: SketchDefinition, solved: SolvedSketch?): AngleSector {
    val put = (constraint as? SketchConstraint.Angle)?.shownAt ?: return inside
    val (a, b) = linesOf(constraint, sketch) ?: return inside
    if (solved == null || (a.ends + b.ends).any { sketch.pointsById[it]?.free == true }) return inside
    val arms = armsOf(a, b, solved) ?: return inside
    return sector(arms, Vec2(put.x, put.y), a.ends.any { it in b.ends })
}

/**
 * An angle between two lines, reading [text]: an arc from where their lines meet, between their arms, reaching
 * [ARC_REACH] of the way to the nearer of their far ends, or, dragged, as far as its text was put, the text there;
 * between parallel lines, its text halfway between their middles.
 */
internal fun angleOf(angle: SketchConstraint.Angle, sketch: SketchDefinition, solved: SolvedSketch, text: String): Annotation? {
    val (a, b) = linesOf(angle, sketch) ?: return null
    if (listOf(a.start, a.end, b.start, b.end).any { sketch.pointsById[it]?.free == true }) return spaceAngleOf(angle, a, b, solved, text)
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
            val sector = sector(arms, put, a.ends.any { it in b.ends })
            Annotation.Angle(
                at,
                if (sector.firstBack) -first else first,
                if (sector.secondBack) -second else second,
                put?.length ?: (far * ARC_REACH),
                text,
                put?.let { lifted(frame, vertex + it) },
                about = sector.takeIf { it.reflex }?.let { if (arms.turn > 0) -frame.z else frame.z },
            )
        }
    }
}

/**
 * An angle between lines [a] and [b] of which either has a point off the plane, drawn in space where they are, as on the
 * plane: from where they meet, or, where they pass without meeting, halfway between where they come nearest; between
 * parallel lines, its text halfway between their middles.
 */
private fun spaceAngleOf(
    angle: SketchConstraint.Angle,
    a: SketchCurve.Line,
    b: SketchCurve.Line,
    solved: SolvedSketch,
    text: String,
): Annotation? {
    val frame = solved.frame
    val ends = spaceEnds(a, b, solved) ?: return null
    val (a0, a1, b0, b1) = ends
    val vertex = spaceVertex(a, b, solved)
    if (vertex == null) return Annotation.Note(ends.reduce(Vec3::plus) * (1.0 / ends.size), text)
    fun arm(from: Vec3, to: Vec3) = (if (to.distanceTo(vertex) >= from.distanceTo(vertex)) to - from else from - to).normalized()
    val far = minOf(maxOf(a0.distanceTo(vertex), a1.distanceTo(vertex)), maxOf(b0.distanceTo(vertex), b1.distanceTo(vertex)))
    val put = angle.shownAt?.let { frame.toWorld(Vec3(it.x, it.y, 0.0)) - frame.origin }?.takeIf { it.length > 0.0 }
    return Annotation.Angle(vertex, arm(a0, a1), arm(b0, b1), put?.length ?: (far * ARC_REACH), text, put?.let { vertex + it })
}

/** The ends of lines [a] and [b] in the model, a free end off the plane at its height; null where one is not there. */
private fun spaceEnds(a: SketchCurve.Line, b: SketchCurve.Line, solved: SolvedSketch): List<Vec3>? =
    listOf(a.start, a.end, b.start, b.end).mapNotNull { id -> solved.geometry.at(id)?.let(solved.frame::toWorld) }.takeIf {
        it.size ==
            LINE_ENDS
    }

/** Where lines [a] and [b] meet in the model, or come nearest; null where they run parallel. */
private fun spaceVertex(a: SketchCurve.Line, b: SketchCurve.Line, solved: SolvedSketch): Vec3? {
    val (a0, a1, b0, b1) = spaceEnds(a, b, solved) ?: return null
    val (v, w) = (a1 - a0) to (b1 - b0)
    val across = v cross w
    return if (across.length <= SPACE_PARALLEL * v.length * w.length) null else nearestMeeting(a0, v, b0, w, across)
}

/**
 * Where the line through [a0] along [v] and the line through [b0] along [w] meet, or, where they pass without meeting,
 * halfway between where they come nearest; [across] is [v] cross [w], not nought.
 */
private fun nearestMeeting(a0: Vec3, v: Vec3, b0: Vec3, w: Vec3, across: Vec3): Vec3 {
    val square = across dot across
    val onA = a0 + v * ((((b0 - a0) cross w) dot across) / square)
    val onB = b0 + w * ((((b0 - a0) cross v) dot across) / square)
    return (onA + onB) * MIDWAY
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

// Lines whose ways' cross product is this small a share of their lengths' product are parallel.
private const val SPACE_PARALLEL = 1e-12

// A line has two ends; two lines, four.
private const val LINE_ENDS = 4

private const val MIDWAY = 0.5
