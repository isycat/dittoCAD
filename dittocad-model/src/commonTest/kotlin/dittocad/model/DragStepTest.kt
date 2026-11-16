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
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What a step of a drag costs a volume with many cuts: the cut dragged, not every cut after it. While the drag goes on
 * the cut is applied after the later cuts that lie clear of it, which find the volume as the step before left it; the
 * volume is the same, and when the drag ends every step goes in its place again and makes what an evaluation from
 * nothing makes. Counted, never timed.
 */
class DragStepTest {
    /** A plate with [count] round holes in a row, 20 apart, each a cut of its own: the plate is F1, hole k is F(k + 1). */
    private fun holed(count: Int): Part {
        val plate = ExtrudeFeature(ProfileDefinition.Rectangle("${PITCH * (count + 1)} mm", "$DEPTH mm"), "$THICK mm")
        return (1..count).fold(Part().adding("plate", plate).first) { part, k -> part.adding("hole $k", hole(PITCH * k, DEPTH / 2)).first }
    }

    private fun hole(x: Double, y: Double, radius: Double = RADIUS) = ExtrudeFeature(
        ProfileDefinition.Circle("$radius mm"),
        "${3 * THICK} mm",
        operation = Operation.Cut(),
        origin = listOf("$x mm", "$y mm", "${-THICK} mm"),
    )

    private fun Part.holeAt(k: Int, x: Double, y: Double, radius: Double = RADIUS): Part =
        updating(FeatureId("F${k + 1}")) { it.copy(definition = hole(x, y, radius)) }

    /** What one evaluation did: elements computed, and results held against every volume. */
    private data class Work(val computed: Int, val checked: Int)

    private fun Evaluator.passing(part: Part): Evaluation = checkNotNull(evaluate(part, passing = true) { false })

    private fun Evaluator.work(evaluate: () -> Evaluation): Pair<Evaluation, Work> {
        val before = Work(computations, resultsChecked)
        val made = evaluate()
        return made to Work(computations - before.computed, resultsChecked - before.checked)
    }

    private fun volumes(evaluation: Evaluation) = evaluation.bodies.mapValues { it.value.properties.volume }

    private fun faces(evaluation: Evaluation) = evaluation.bodies.mapValues { (_, body) -> body.faces.map { it.name.value } }

    private fun said(evaluation: Evaluation) = evaluation.problems.map { "${it.feature}: ${it.said}" }

    /** [passed], a step of a drag, holds the volumes [fresh] does: the same of each, its faces named the same, the same said. */
    private fun assertSameVolumes(fresh: Evaluation, passed: Evaluation, what: String) {
        assertEquals(fresh.order, passed.order, "the order, $what")
        assertEquals(said(fresh), said(passed), "the problems, $what")
        assertEquals(fresh.outcomes.mapValues { it.value::class }, passed.outcomes.mapValues { it.value::class }, "the outcomes, $what")
        assertEquals(fresh.bodies.keys, passed.bodies.keys, "the volumes there, $what")
        fresh.bodies.forEach { (id, body) ->
            val other = passed.bodies.getValue(id)
            val (volume, otherVolume) = body.properties.volume to other.properties.volume
            assertTrue(abs(volume - otherVolume) <= NEAR * volume, "the volume of $id, $what: $volume, $otherVolume")
            assertEquals(body.faces.map { it.name.value }.sorted(), other.faces.map { it.name.value }.sorted(), "the faces of $id, $what")
        }
    }

    /** [settled], evaluated after a drag, is [fresh] itself: every face in its place, every volume to the last digit. */
    private fun assertTheSame(fresh: Evaluation, settled: Evaluation, what: String) {
        assertTrue(settled.inOrder, "every step in its place, $what")
        assertEquals(fresh.order, settled.order, "the order, $what")
        assertEquals(said(fresh), said(settled), "the problems, $what")
        assertEquals(fresh.outcomes, settled.outcomes, "the outcomes, $what")
        assertEquals(faces(fresh), faces(settled), "the faces, $what")
        assertEquals(volumes(fresh), volumes(settled), "the volumes, $what")
    }

    @Test
    fun aStepOfADragComputesTheCutDraggedAndNoCutAfterIt() {
        val steps = listOf(FEW, MANY).map { count ->
            val part = holed(count)
            val evaluator = Evaluator()
            assertEquals(emptyList(), evaluator.evaluate(part).problems)
            // The first step applies every later cut to the plate without the first hole, once.
            val dragged = (1..DRAG).map { step -> part.holeAt(1, PITCH, DEPTH / 2 + step) }
            val (first, began) = evaluator.work { evaluator.passing(dragged.first()) }
            assertEquals(count, began.computed, "computed as the drag of $count begins")
            assertFalse(first.inOrder, "the first hole applied after the rest")
            val later = dragged.drop(1).map { step ->
                val (made, work) = evaluator.work { evaluator.passing(step) }
                assertFalse(made.inOrder, "the first hole applied after the rest")
                assertSameVolumes(Evaluator().evaluate(step), made, "a step of the drag of $count")
                work
            }
            // The drag over: the first hole in its place, and every cut after it applied to the plate with it there.
            val (settled, ended) = evaluator.work { evaluator.evaluate(dragged.last()) }
            assertEquals(count, ended.computed, "computed as the drag of $count ends")
            assertTheSame(Evaluator().evaluate(dragged.last()), settled, "the drag of $count over")
            later
        }
        steps.flatten().forEach { assertEquals(Work(computed = 1, checked = 0), it, "a step of the drag: $steps") }
    }

    @Test
    fun aStepBackToWhereTheDragBeganComputesNothing() {
        val part = holed(FEW)
        val evaluator = Evaluator()
        val began = evaluator.evaluate(part)
        (1..DRAG).forEach { step -> evaluator.passing(part.holeAt(1, PITCH, DEPTH / 2 + step)) }
        val (back, work) = evaluator.work { evaluator.passing(part) }
        assertEquals(Work(computed = 0, checked = 0), work, "back where the drag began")
        assertTrue(back.inOrder, "every step in its place")
        assertEquals(faces(began), faces(back))
    }

    @Test
    fun aCutDraggedOntoAnotherIsAppliedInItsPlace() {
        val part = holed(FEW)
        val evaluator = Evaluator()
        evaluator.evaluate(part)
        // Onto the second hole, the two rims crossing: the second hole cuts what the first left, as the order has it.
        val onto = part.holeAt(1, 2 * PITCH - RADIUS, DEPTH / 2)
        val crossed = evaluator.passing(onto)
        assertTrue(crossed.inOrder, "the first hole in its place where it meets the second")
        assertTheSame(Evaluator().evaluate(onto), crossed, "the first hole across the second")
        // And off it again, the other way.
        val off = part.holeAt(1, PITCH, DEPTH / 2 - 2 * RADIUS)
        val clear = evaluator.passing(off)
        assertFalse(clear.inOrder, "the first hole applied after the rest where it lies clear of them")
        assertSameVolumes(Evaluator().evaluate(off), clear, "the first hole clear again")
        assertTheSame(Evaluator().evaluate(off), evaluator.evaluate(off), "the drag over")
    }

    @Test
    fun aCutThatLeavesTheVolumeInPiecesIsAppliedInItsPlace() {
        // A slot across the whole plate between two holes, its pieces a volume each: what follows acts on the pieces.
        val part = holed(FEW)
        val slot = { x: Double ->
            ExtrudeFeature(
                ProfileDefinition.Rectangle("2 mm", "${3 * DEPTH} mm"),
                "${3 * THICK} mm",
                operation = Operation.Cut(),
                origin = listOf("$x mm", "${-DEPTH} mm", "${-THICK} mm"),
            )
        }
        val hole = part.features[1].id
        val slotted = part.updating(hole) { it.copy(definition = slot(PITCH * 1.5), apart = true) }
        val evaluator = Evaluator()
        evaluator.evaluate(part)
        val cut = evaluator.passing(slotted)
        assertTrue(cut.inOrder, "the slot in its place")
        assertEquals(2, cut.bodies.size, "the pieces of the plate")
        assertTheSame(Evaluator().evaluate(slotted), cut, "the plate cut in two")
        val moved = part.updating(hole) { it.copy(definition = slot(PITCH * 2.5), apart = true) }
        assertTheSame(Evaluator().evaluate(moved), evaluator.passing(moved), "the slot moved on")
    }

    /** A closed sketch of lines round the square of [side] whose low corner is at [x], [y]. */
    private fun square(x: Double, y: Double, side: Double): SketchDefinition {
        val corners = listOf(x to y, x + side to y, x + side to y + side, x to y + side)
        val points = corners.mapIndexed { i, (px, py) -> SketchPoint(SketchPointId("P${i + 1}"), px, py) }
        val curves = points.indices.map { i ->
            SketchCurve.Line(SketchCurveId("C${points.size + i + 1}"), points[i].id, points[(i + 1) % points.size].id)
        }
        return SketchDefinition(points = points, curves = curves, nextId = 2 * points.size + 1)
    }

    /**
     * A plate with [count] square pockets cut through it, each from a sketch on the plate's top face, as they are made
     * in the window, and a chamfer of the whole plate after them: pocket k's sketch is F(2k + 1), its cut F(2k + 2).
     */
    private fun pocketed(count: Int): Part {
        val plate = ExtrudeFeature(ProfileDefinition.Rectangle("${PITCH * (count + 1)} mm", "$DEPTH mm"), "$THICK mm")
        val cut = (1..count).fold(Part().adding("plate", plate).first) { part, k ->
            val (sketched, sketch) = part.adding("pocket sketch $k", SketchFeature(onTop(square(PITCH * k, DEPTH / 2, SIDE))))
            val through = ExtrudeFeature(
                ProfileDefinition.Sketched(sketch),
                "-$THICK mm",
                operation = Operation.Cut(),
                extent = Extent.ThroughAll(Direction.AGAINST),
            )
            sketched.adding("pocket $k", through).first
        }
        return cut.adding("chamfer", BlendFeature(emptyList(), "0.5 mm", BlendShape.CHAMFER, bodies = listOf(BodyId("F1")))).first
    }

    /** [sketch] drawn on the top face of the plate, F1. */
    private fun onTop(sketch: SketchDefinition) = sketch.copy(faceLink = linkTo(BodyId("F1"), FaceName("F1.top")))

    @Test
    fun aPocketDrawnOnAFaceIsDraggedAsACutIsAndWhatReadsTheWholeVolumeComesAfterIt() {
        val steps = listOf(POCKETS, 2 * POCKETS).map { count ->
            val part = pocketed(count)
            val evaluator = Evaluator()
            assertEquals(emptyList(), evaluator.evaluate(part).problems)
            val sketch = part.features[1].id
            val dragged = (1..POCKET_DRAG).map { step ->
                part.updating(sketch) { it.copy(definition = SketchFeature(onTop(square(PITCH, DEPTH / 2 - step, SIDE)))) }
            }
            evaluator.passing(dragged.first())
            val later = dragged.drop(1).map { step ->
                val (made, work) = evaluator.work { evaluator.passing(step) }
                assertFalse(made.inOrder, "the first pocket applied after the rest")
                assertSameVolumes(Evaluator().evaluate(step), made, "a step of the drag of $count")
                work.computed
            }
            assertTheSame(Evaluator().evaluate(dragged.last()), evaluator.evaluate(dragged.last()), "the drag of $count over")
            later
        }
        // The sketch dragged, its pocket and the chamfer of the plate it changed, however many pockets come between them.
        steps.flatten().forEach { assertEquals(3, it, "computed a step of the drag: $steps") }
    }

    /** Random drags of random cuts, and of the plate under them, each step what a fresh evaluation makes, each end the very same. */
    @Test
    fun anyDragMakesAtEachStepWhatAFreshEvaluationMakesAndAtItsEndTheVerySame() {
        val random = Random(SEED)
        val evaluator = Evaluator()
        val start = holed(HOLES)
        evaluator.evaluate(start)
        (1..DRAGS).fold(start) { before, drag ->
            val k = 1 + random.nextInt(HOLES)
            val ended = (1..1 + random.nextInt(DRAG)).fold(before) { part, step ->
                // Now and then another hole, a wider one, one on its neighbour or off the plate, or the plate itself thicker.
                val next = when (random.nextInt(8)) {
                    0 -> part.holeAt(1 + random.nextInt(HOLES), PITCH * (1 + random.nextInt(HOLES)), DEPTH * random.nextDouble())
                    1 -> part.holeAt(k, PITCH * k + random.nextDouble(-PITCH, PITCH), DEPTH / 2, RADIUS * (1 + random.nextInt(3)))
                    2 -> part.updating(FeatureId("F1")) {
                        it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "${THICK + random.nextInt(3)} mm"))
                    }
                    3 -> before
                    else -> part.holeAt(k, PITCH * k + random.nextDouble(-RADIUS, RADIUS), DEPTH * random.nextDouble(-0.2, 1.2))
                }
                assertSameVolumes(Evaluator().evaluate(next), evaluator.passing(next), "step $step of drag $drag")
                next
            }
            assertTheSame(Evaluator().evaluate(ended), evaluator.evaluate(ended), "drag $drag over")
            ended
        }
    }

    private companion object {
        const val SEED = 20261116
        const val FEW = 6
        const val MANY = 12
        const val PITCH = 20.0
        const val DEPTH = 40.0
        const val THICK = 10.0
        const val RADIUS = 3.0
        const val SIDE = 6.0

        /** How many steps a drag takes. */
        const val DRAG = 5
        const val POCKETS = 2
        const val POCKET_DRAG = 3
        const val HOLES = 5
        const val DRAGS = 12

        /** Two volumes are the same where they differ by less than this share: faces summed in another order round otherwise. */
        const val NEAR = 1e-12
    }
}
