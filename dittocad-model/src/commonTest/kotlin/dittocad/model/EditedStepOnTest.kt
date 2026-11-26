package dittocad.model

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.linkTo
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Change isolation within a part (PERF-29): an edit of one step goes through that step and those after it in the order,
 * never again through those before it, which the evaluation before made as they are made now. What it makes is what an
 * evaluation from nothing makes. Counted, never timed.
 */
class EditedStepOnTest {
    private fun block(height: String, at: Int) = ExtrudeFeature(
        ProfileDefinition.Rectangle("20 mm", "20 mm"),
        height,
        origin = listOf("${(at % ROW) * 30} mm", "${(at / ROW) * 30} mm", "0 mm"),
    )

    /** [count] blocks side by side, apart from each other, each a volume of its own. */
    private fun blocks(count: Int): Part =
        (0 until count).fold(Part()) { part, i -> part.adding("block ${i + 1}", block("10 mm", i)).first }

    private fun outline(vararg corners: Pair<Double, Double>): SketchDefinition {
        val points = corners.mapIndexed { i, (x, y) -> SketchPoint(SketchPointId("P${i + 1}"), x, y) }
        val curves = points.indices.map { i ->
            SketchCurve.Line(SketchCurveId("C${points.size + i + 1}"), points[i].id, points[(i + 1) % points.size].id)
        }
        return SketchDefinition(points = points, curves = curves, nextId = 2 * points.size + 1)
    }

    /**
     * [count] brackets side by side, each a sketch, a plate extruded from it, a sketch on the plate's top, a cut of that
     * sketch through everything and a chamfer of the plate: bracket k's are features 5k + 1 to 5k + 5.
     */
    private fun brackets(count: Int): Part = (0 until count).fold(Part()) { part, k ->
        val rectangle = outline(0.0 to 0.0, 40.0 to 0.0, 40.0 to 30.0, 0.0 to 30.0)
        val (drawn, base) = part.adding("base ${k + 1}", SketchFeature(rectangle.copy(origin = listOf("${k * 60} mm", "0 mm", "0 mm"))))
        val (made, plate) = drawn.adding("plate ${k + 1}", ExtrudeFeature(ProfileDefinition.Sketched(base), "10 mm"))
        val square = outline(5.0 to 5.0, 15.0 to 5.0, 15.0 to 15.0, 5.0 to 15.0)
        val on = square.copy(faceLink = linkTo(BodyId(plate.value), FaceName("${plate.value}.top")))
        val (sketched, pocket) = made.adding("pocket sketch ${k + 1}", SketchFeature(on))
        val cut =
            ExtrudeFeature(
                ProfileDefinition.Sketched(pocket),
                "-5 mm",
                operation = Operation.Cut(),
                extent = Extent.ThroughAll(Direction.AGAINST),
            )
        val (pocketed, _) = sketched.adding("pocket ${k + 1}", cut)
        pocketed.adding(
            "chamfer ${k + 1}",
            BlendFeature(emptyList(), "0.5 mm", BlendShape.CHAMFER, bodies = listOf(BodyId(plate.value))),
        ).first
    }

    private fun Part.height(id: FeatureId, height: String): Part =
        updating(id) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = height)) }

    /** The steps [evaluator] goes through evaluating [part]. */
    private fun Evaluator.stepsOf(part: Part): Int {
        val before = stepsTaken
        assertEquals(emptyList(), evaluate(part).problems)
        return stepsTaken - before
    }

    @Test
    fun anEditOfTheLastOfManyBlocksGoesThroughThatStepAlone() {
        val steps = listOf(FEW, MANY).map { count ->
            val evaluator = Evaluator()
            val last = FeatureId("F$count")
            val part = blocks(count)
            evaluator.evaluate(part)
            // The first edit of a step goes through every step once more, and keeps what was made before it.
            evaluator.evaluate(part.height(last, "11 mm"))
            (2..EDITS).map { k ->
                val edited = part.height(last, "${10 + k} mm")
                evaluator.stepsOf(edited).also { assertSame(Evaluator().evaluate(edited), evaluator.evaluate(edited)) }
            }.distinct()
        }
        assertEquals(listOf(listOf(1), listOf(1)), steps, "the edited block's step alone, among $FEW blocks and among $MANY")
    }

    @Test
    fun anEditOfTheFirstOfManyBlocksGoesThroughThatStepAlone() {
        val steps = listOf(FEW, MANY).map { count ->
            val evaluator = Evaluator()
            val first = FeatureId("F1")
            val part = blocks(count)
            evaluator.evaluate(part)
            evaluator.evaluate(part.height(first, "11 mm"))
            (2..EDITS).map { k ->
                val edited = part.height(first, "${10 + k} mm")
                evaluator.stepsOf(edited).also { assertSame(Evaluator().evaluate(edited), evaluator.evaluate(edited)) }
            }.drop(1).distinct()
        }
        // The first edit again goes through every step after it once more; from then on nothing after it reads what it makes.
        assertEquals(listOf(listOf(1), listOf(1)), steps, "the edited block's step alone, among $FEW blocks and among $MANY")
    }

    @Test
    fun anEditGoesThroughTheEditedStepAndThoseAfterIt() {
        val part = brackets(BRACKETS)
        val evaluator = Evaluator()
        val order = evaluator.evaluate(part).order
        // The second bracket's plate: itself and every step the order puts after it.
        val plate = FeatureId("F7")
        evaluator.evaluate(part.height(plate, "11 mm"))
        val after = order.size - order.indexOf(plate)
        listOf("12 mm", "13 mm", "11 mm").forEach { height ->
            val edited = part.height(plate, height)
            assertEquals(after, evaluator.stepsOf(edited), "the plate $height thick")
            assertSame(Evaluator().evaluate(edited), evaluator.evaluate(edited))
        }
    }

    /** Random edits, most of them again of the step edited last, each evaluated on from the last: each makes what an evaluation from nothing does. */
    @Test
    fun anyRunOfEditsMakesWhatAFreshEvaluationMakes() {
        val random = Random(SEED)
        val evaluator = Evaluator()
        val start = brackets(BRACKETS)
        val extrusions = start.features.filter { it.definition is ExtrudeFeature }.map { it.id }
        var edited = extrusions.first()
        (1..RANDOM_EDITS).fold(start) { before, _ ->
            if (random.nextInt(4) == 0) edited = extrusions.random(random)
            val definition = before.feature(edited).definition as ExtrudeFeature
            val sign = if (definition.distance.startsWith("-")) "-" else ""
            val part = before.height(edited, "$sign${4 + random.nextInt(8)} mm")
            assertSame(Evaluator().evaluate(part), evaluator.evaluate(part))
            part
        }
    }

    /** [actual] made what [expected], an evaluation from nothing, made: the same volumes in the same order, outcomes and problems. */
    private fun assertSame(expected: Evaluation, actual: Evaluation) {
        assertEquals(expected.order, actual.order)
        assertEquals(expected.bodies.keys.toList(), actual.bodies.keys.toList())
        assertEquals(expected.bodies.mapValues { it.value.properties.volume }, actual.bodies.mapValues { it.value.properties.volume })
        assertEquals(expected.outcomes, actual.outcomes)
        assertEquals(expected.problems.map { "${it.feature}: ${it.said}" }, actual.problems.map { "${it.feature}: ${it.said}" })
        assertEquals(expected.featureBodies.mapValues { it.value.keys.toList() }, actual.featureBodies.mapValues { it.value.keys.toList() })
        assertEquals(expected.tools.keys, actual.tools.keys)
    }

    private companion object {
        const val FEW = 40
        const val MANY = 400
        const val ROW = 20
        const val EDITS = 4
        const val BRACKETS = 4
        const val SEED = 29
        const val RANDOM_EDITS = 40
    }
}
