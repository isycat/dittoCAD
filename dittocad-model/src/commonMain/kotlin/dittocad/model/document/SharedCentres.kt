package dittocad.model.document

/**
 * [this] sketch with no two circles or arcs sharing a centre point: each after the first round a point has a centre of
 * its own there, held concentric with the first by a constraint that can be taken away. Rounds an offset holds keep
 * the centre they share, as the offset is made round it.
 */
fun SketchDefinition.withCentresApart(): SketchDefinition {
    val offsets = constraints.filterIsInstance<SketchConstraint.Offset>().flatMap { listOf(it.curve, it.from) }.toSet()
    val sharing = curves.filterIsInstance<SketchCurve.Round>().filter { it.id !in offsets }.groupBy { it.centre }.values
        .filter { it.size > 1 }
    return sharing.fold(this) { sketch, rounds ->
        val first = rounds.first()
        val at = sketch.points.first { it.id == first.centre }
        rounds.drop(1).fold(sketch) { next, round ->
            val (placed, centre) = next.addingPoint(at.x, at.y)
            placed.copy(
                curves = placed.curves.map {
                    if (it.id ==
                        round.id
                    ) {
                        it.through(it.id) { point -> if (point == round.centre) centre else point }
                    } else {
                        it
                    }
                },
            )
                .constrained(SketchConstraint.Concentric(round.id, first.id))
        }
    }
}

/** [this] part with every sketch's circles and arcs apart in their centres ([withCentresApart]). */
fun Part.withCentresApart(): Part = copy(
    features = features.map { feature ->
        (feature.definition as? SketchFeature)?.let { feature.copy(definition = it.copy(sketch = it.sketch.withCentresApart())) } ?: feature
    },
)
