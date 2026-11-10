package dittocad.bench

import dittocad.kernel.mesh.Tessellator
import dittocad.model.document.Axis
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator

/**
 * Owner report 276's part: [plates] plates side by side, each a volume of its own, each with a hole through it and a
 * pattern of that hole, [holes] holes a plate: three features a plate. Plate k is feature 3k + 1, its hole 3k + 2 and
 * its pattern 3k + 3.
 */
internal fun platesPart(plates: Int = PLATES, holes: Int = HOLES): Part = (0 until plates).fold(Part()) { part, k ->
    val across = "${k * PITCH} mm"
    val (plated, _) = part.adding(
        "plate ${k + 1}",
        FeatureDefinition.Extrude(
            ProfileDefinition.Rectangle("${holes * 8 + 2} mm", "20 mm"),
            "10 mm",
            origin = listOf("0 mm", across, "0 mm"),
        ),
    )
    val hole = FeatureDefinition.Extrude(
        ProfileDefinition.Circle("3 mm"),
        "30 mm",
        origin = listOf("5 mm", "${k * PITCH + 10} mm", "-10 mm"),
        operation = Operation.Cut(),
    )
    val (holed, cut) = plated.adding("hole ${k + 1}", hole)
    holed.adding("holes ${k + 1}", FeatureDefinition.Pattern(cut, Placement.Along(Axis.X, "8 mm"), "$holes", Operation.Cut())).first
}

private fun Part.withThickness(plate: Int, thickness: String): Part = updating(FeatureId("F${3 * plate + 1}")) {
    it.copy(definition = (it.definition as FeatureDefinition.Extrude).copy(distance = thickness))
}

private fun Part.withCount(plate: Int, count: Int): Part = updating(FeatureId("F${3 * plate + 3}")) {
    it.copy(definition = (it.definition as FeatureDefinition.Pattern).copy(count = "$count"))
}

/** How many features [change] makes [evaluator], warm on [from], compute anew. */
private fun recomputed(evaluator: Evaluator, from: Part, change: Part): Int {
    evaluator.evaluate(from)
    val before = evaluator.computations
    evaluator.evaluate(change)
    return evaluator.computations - before
}

/** Opening, editing and undoing on the 25-plate part, with how many of its features each edit computes anew. */
internal fun platesTimings(): List<Timing> {
    val part = platesPart()
    val features = part.features.size
    val opened = Evaluator().evaluate(part)
    val warm = Evaluator().also { it.evaluate(part) }
    val thicknesses = generateSequence(1) { it + 1 }.map { "${10.0 + it * STEP} mm" }.iterator()
    val counts = generateSequence(0) { it + 1 }.map { HOLES - 1 - it % COUNTS }.iterator()
    val middle = PLATES / 2
    val thicker = recomputed(Evaluator(), part, part.withThickness(middle, "11 mm"))
    val fewer = recomputed(Evaluator(), part, part.withCount(PLATES - 1, HOLES - 1))
    val undone = Evaluator().let { evaluator ->
        evaluator.evaluate(part)
        evaluator.evaluate(part.withCount(PLATES - 1, HOLES - 1))
        val before = evaluator.computations
        evaluator.evaluate(part)
        evaluator.computations - before
    }
    return listOf(
        time("open the $PLATES-plate, ${PLATES * HOLES}-hole part: evaluate its $features features, cold", warmups = 1, runs = 3) {
            Evaluator().evaluate(part)
        },
        time("open it: mesh its ${opened.bodies.size} volumes, 0.02 mm chord", warmups = 1, runs = 3) {
            opened.bodies.values.forEach { Tessellator(CHORD).mesh(it).orThrow() }
        },
        time("edit one plate's thickness ($thicker of $features features computed anew)", warmups = 2, runs = 5) {
            warm.evaluate(part.withThickness(middle, thicknesses.next()))
        },
        time("edit the last pattern's count ($fewer of $features features computed anew)", warmups = 2, runs = 5) {
            warm.evaluate(part.withCount(PLATES - 1, counts.next()))
        },
        time("undo an edit of the last pattern's count ($undone of $features features computed anew)", warmups = 2, runs = 5) {
            warm.evaluate(part.withCount(PLATES - 1, HOLES - 1))
            warm.evaluate(part)
        },
    )
}

private const val PLATES = 25
private const val HOLES = 40
private const val PITCH = 30
private const val STEP = 1e-3
private const val CHORD = 0.02
private const val COUNTS = 7
