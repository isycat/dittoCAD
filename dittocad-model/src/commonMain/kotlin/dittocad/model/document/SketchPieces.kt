package dittocad.model.document

import dittocad.kernel.math.Vec2

fun SketchDefinition.splitLine(line: SketchCurve.Line, at: Vec2, place: Double, placeOf: (SketchPointId) -> Double): SketchDefinition {
    val middle = if (place == 1.0 - place) {
        constraints.asSequence().filterIsInstance<SketchConstraint.Midpoint>().firstOrNull { it.line == line.id }
    } else {
        null
    }
    val (drawn, joint) = middle?.let { this to it.point } ?: addingPoint(at.x, at.y)
    val (both, pieces) = drawn.linePieces(line, joint, joint)
    val (a, b) = pieces
    val held = if (middle == null) {
        both
    } else {
        both.copy(constraints = constraints.map { if (it === middle) SketchConstraint.Equal(a, b) else it })
    }
    return held.withPieces(line, pieces, SketchCut.SPLIT) { if (placeOf(it) <= place) a else b }
}

fun SketchDefinition.linePieces(
    line: SketchCurve.Line,
    cutFrom: SketchPointId?,
    cutTo: SketchPointId?,
): Pair<SketchDefinition, List<SketchCurveId>> =
    listOfNotNull(cutFrom?.let { line.start to it }, cutTo?.let { it to line.end }).fold(this to emptyList()) { (sketch, made), (a, b) ->
        sketch.addingCurve { line.copy(id = it, start = a, end = b) }.let { (next, id) -> next to made + id }
    }

/** Replace [original] with the [pieces] already drawn, keeping each point on the piece that contains it. */
fun SketchDefinition.withPieces(
    original: SketchCurve,
    pieces: List<SketchCurveId>,
    cut: SketchCut,
    pieceAt: (SketchPointId) -> SketchCurveId?,
): SketchDefinition {
    val carried = Carried(original, pieces, cut, pieceAt)
    // Only the original endpoints define the full length and midpoint, never either shorter piece.
    val span = (original as? SketchCurve.Line)?.takeIf { cut == SketchCut.SPLIT && constraints.any(carried::needsSpan) }
    val kept = curves.mapNotNull { if (it.id == original.id) span?.copy(construction = true) else it }
    val inLine = pieces.takeIf { original is SketchCurve.Line && it.size == 2 }?.let { (a, b) -> SketchConstraint.Collinear(a, b) }
    return copy(curves = kept, constraints = constraints.flatMap(carried::of) + listOfNotNull(inLine))
}

private class Carried(
    private val original: SketchCurve,
    private val pieces: List<SketchCurveId>,
    private val cut: SketchCut,
    private val pieceAt: (SketchPointId) -> SketchCurveId?,
) {
    private val curve = original.id

    // Split lines share a supporting line and split rounds share a centre and a point on the circle.
    private val supports = if (cut == SketchCut.SPLIT) pieces.take(1) else pieces

    fun needsSpan(constraint: SketchConstraint): Boolean = when (constraint) {
        is SketchConstraint.Midpoint -> constraint.line == curve
        is SketchConstraint.Equal -> constraint.a == curve || constraint.b == curve
        is SketchConstraint.UsesEdge -> constraint.curve == curve
        else -> false
    }

    fun of(constraint: SketchConstraint): List<SketchConstraint> = when (constraint) {
        is SketchConstraint.Horizontal -> on(constraint.line, constraint) { constraint.copy(line = it) }
        is SketchConstraint.Vertical -> on(constraint.line, constraint) { constraint.copy(line = it) }
        is SketchConstraint.Radius -> on(constraint.curve, constraint) { constraint.copy(curve = it) }
        is SketchConstraint.Parallel -> tied(constraint.a, constraint.b, constraint, SketchConstraint::Parallel)
        is SketchConstraint.Collinear -> tied(constraint.a, constraint.b, constraint, SketchConstraint::Collinear)
        is SketchConstraint.Perpendicular -> tied(constraint.a, constraint.b, constraint, SketchConstraint::Perpendicular)
        is SketchConstraint.Concentric -> tied(constraint.a, constraint.b, constraint, SketchConstraint::Concentric)
        is SketchConstraint.Tangent -> tangent(constraint)
        is SketchConstraint.Equal -> if (original is SketchCurve.Round) {
            tied(constraint.a, constraint.b, constraint, SketchConstraint::Equal).take(1)
        } else {
            whole(constraint)
        }
        is SketchConstraint.Midpoint -> whole(constraint)
        else -> located(constraint)
    }

    private fun whole(constraint: SketchConstraint) = listOfNotNull(constraint.takeUnless { cut == SketchCut.TRIM && needsSpan(it) })

    private fun located(constraint: SketchConstraint): List<SketchConstraint> = when (constraint) {
        is SketchConstraint.UsesEdge -> when {
            constraint.curve != curve || (cut == SketchCut.SPLIT && original is SketchCurve.Line) -> listOf(constraint)
            else -> pieces.map { constraint.copy(curve = it) }
        }
        is SketchConstraint.Offset -> when (curve) {
            constraint.from -> pieces.take(1).map { constraint.copy(from = it) }
            constraint.curve -> pieces.map { constraint.copy(curve = it) }
            else -> listOf(constraint)
        }
        is SketchConstraint.Symmetric -> if (constraint.line == curve) {
            pieces.take(1).map { constraint.copy(line = it) }
        } else {
            listOf(constraint)
        }
        is SketchConstraint.OnCurve -> if (constraint.curve == curve) {
            listOfNotNull(pieceAt(constraint.point)?.let { constraint.copy(curve = it) })
        } else {
            listOf(constraint)
        }
        else -> dimensions(constraint)
    }

    private fun dimensions(constraint: SketchConstraint): List<SketchConstraint> = when (constraint) {
        is SketchConstraint.PointGap -> when {
            constraint.curve != curve -> listOf(constraint)
            cut == SketchCut.TRIM -> emptyList()
            else -> listOf(constraint.copy(curve = pieceAt(constraint.point) ?: pieces.first()))
        }
        is SketchConstraint.CurveGap -> splitOnly(constraint.a, constraint.b, constraint) { a, b -> constraint.copy(a = a, b = b) }
        is SketchConstraint.RoundsTouching -> splitOnly(constraint.a, constraint.b, constraint, SketchConstraint::RoundsTouching)
        is SketchConstraint.Angle -> tied(constraint.a, constraint.b, constraint) { a, b -> constraint.copy(a = a, b = b) }.take(1)
        is SketchConstraint.LinearPattern -> if (constraint.along == curve) {
            pieces.take(1).map { constraint.copy(along = it) }
        } else {
            listOf(constraint)
        }
        else -> listOf(constraint)
    }

    private fun tangent(constraint: SketchConstraint.Tangent): List<SketchConstraint> {
        if (curve != constraint.line && curve != constraint.curve) return listOf(constraint)
        val piece = if (constraint.at == null) pieces.firstOrNull() else pieceAt(constraint.at)
        return listOfNotNull(piece?.let { if (curve == constraint.line) constraint.copy(line = it) else constraint.copy(curve = it) })
    }

    private fun on(id: SketchCurveId, constraint: SketchConstraint, make: (SketchCurveId) -> SketchConstraint) =
        if (id == curve) supports.map(make) else listOf(constraint)

    private fun splitOnly(
        a: SketchCurveId,
        b: SketchCurveId,
        constraint: SketchConstraint,
        make: (SketchCurveId, SketchCurveId) -> SketchConstraint,
    ) = if (cut == SketchCut.TRIM && (a == curve || b == curve)) emptyList() else tied(a, b, constraint, make)

    private fun tied(
        a: SketchCurveId,
        b: SketchCurveId,
        constraint: SketchConstraint,
        make: (SketchCurveId, SketchCurveId) -> SketchConstraint,
    ): List<SketchConstraint> = when (curve) {
        a -> supports.map { make(it, b) }
        b -> supports.map { make(a, it) }
        else -> listOf(constraint)
    }
}
