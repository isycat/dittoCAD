package dittocad.model

import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.DraftFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.evaluation.DragRefits
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.PreviewEdit
import dittocad.model.evaluation.PreviewRun
import kotlin.math.atan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DragRefitsTest {
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val fit = Tolerance.DEFAULT
    private val feature = FeatureId("F2")
    private val top = FaceName("box.top")

    private fun box() = Solids.box(Vec3(6.0, 5.0, 4.0), "box").orThrow()

    private fun lift(id: FeatureId, amount: Int) = FaceMoveFeature(FaceReference("${id.value}.top"), "$amount mm")

    private fun Evaluator.passing(part: Part) = assertNotNull(evaluate(part, passing = true) { false }).also {
        assertEquals(emptyList(), it.problems)
    }

    private fun Evaluation.solid(block: FeatureId) = solids.getValue(BodyId.of(block))

    private fun samePart(expected: Body, made: Body) {
        assertEquals(expected.properties.volume, made.properties.volume, fit.linear)
        assertEquals(expected.faces.map { it.name }, made.faces.map { it.name })
        expected.faces.zip(made.faces).forEach { (one, other) ->
            assertEquals(one.origins, other.origins)
            assertEquals(one.surface, other.surface)
            assertEquals(one.forward, other.forward)
            assertEquals(one.loops.map { it.coedges.size }, other.loops.map { it.coedges.size })
            one.edges.zip(other.edges).forEach { (a, b) ->
                assertTrue(a.startVertex.position.distanceTo(b.startVertex.position) <= fit.linear)
                assertTrue(a.midpoint.distanceTo(b.midpoint) <= fit.linear)
                assertTrue(a.endVertex.position.distanceTo(b.endVertex.position) <= fit.linear)
            }
        }
    }

    private fun drag(change: (FeatureId, Int) -> FeatureDefinition) {
        val (base, block) = Part().adding("plate", plate)
        val (first, edit) = base.adding("change", change(block, 1))
        val values = (1..10).map { n -> first.updating(edit) { it.copy(definition = change(block, n)) } }
        val refits = DragRefits()
        val evaluator = Evaluator(previews = refits)
        val shown = values.mapIndexed { index, part ->
            evaluator.passing(part).also { assertEquals(index > 0, it.provisional) }
        }
        assertEquals(9, refits.attempts)
        evaluator.endPreview()
        fun settled(index: Int) {
            val part = values[index]
            val made = evaluator.evaluate(part)
            val typed = Evaluator().evaluate(part)
            assertEquals(emptyList(), made.problems)
            assertFalse(made.provisional)
            assertNotSame(shown[index].solid(block), made.solid(block))
            samePart(typed.solid(block), made.solid(block))
            samePart(typed.solid(block), shown[index].solid(block))
        }
        settled(values.lastIndex)
        settled(values.lastIndex - 1)
        assertEquals(0, refits.attempts)
    }

    @Test
    fun liftingThroughTenDistancesAndUndoingMatchesTypingBothValues() = drag(::lift)

    @Test
    fun draftingThroughTenAnglesAndUndoingMatchesTypingBothValues() = drag { block, angle ->
        val sides = (0..1).map { FaceReference("${block.value}.side$it") }
        DraftFeature(sides, "$angle deg")
    }

    @Test
    fun neitherThePreviewNorItsShellReachesAPauseOrAnotherEvaluator() {
        val (base, block) = Part().adding("plate", plate)
        val (first, move) = base.adding("move", lift(block, 1))
        val shell = ShellFeature("2 mm", open = listOf(FaceReference("${block.value}.top")))
        val (part, _) = first.adding("shell", shell)
        fun changed(amount: Int) = part.updating(move) { it.copy(definition = lift(block, amount)) }
        val evaluator = Evaluator(previews = DragRefits())
        assertFalse(evaluator.passing(part).provisional)
        val next = changed(2)
        val shown = evaluator.passing(next)
        assertTrue(shown.provisional)
        val fresh = Evaluator().evaluate(next)
        listOf(evaluator.lending().evaluate(next), evaluator.evaluate(next)).forEach { result ->
            assertFalse(result.provisional)
            assertNotSame(shown.solid(block), result.solid(block))
            samePart(fresh.solid(block), result.solid(block))
        }
        assertTrue(evaluator.passing(changed(3)).provisional)
        evaluator.endPreview()
        assertFalse(evaluator.passing(changed(4)).provisional)
    }

    private fun assertNearVolume(made: Body, by: Double) {
        assertEquals(6.0 * 5.0 * (4.0 + by), made.properties.volume, fit.linear)
    }

    @Test
    fun oneClosedFaceEndsAllAttemptsUntilRelease() {
        val stock = box()
        val previews = DragRefits()
        fun step(by: Double) = PreviewRun(previews).also {
            val result = it.step(feature, fit).move(stock, top, by)
            if (by > 0) assertNearVolume(result.orThrow(), by)
        }
        assertFalse(step(0.5).provisional)
        assertFalse(step(-4.0).provisional)
        for (index in 1..10) assertFalse(step(index / 20.0).provisional)
        assertEquals(1, previews.attempts)
        previews.endGesture()
        assertFalse(step(0.5).provisional)
        assertTrue(step(0.6).provisional)
        assertEquals(1, previews.attempts)
    }

    @Test
    fun aRefitBelongsToOneBodyAndOnePickAtOneTolerance() {
        val stock = box()
        val previews = DragRefits()
        val move = PreviewEdit.Move(feature, stock, fit, top, 0.5)
        previews.made(move, Shells.moveFace(stock, top, 0.5, fit).orThrow())
        val side = FaceName("box.side0")
        assertNull(previews.refit(PreviewEdit.Move(feature, box(), fit, top, 0.7)))
        assertNull(previews.refit(PreviewEdit.Move(feature, stock, fit.copy(beside = fit.linear), top, 0.7)))
        assertNull(previews.refit(PreviewEdit.Move(FeatureId("F3"), stock, fit, top, 0.7)))
        assertNull(previews.refit(PreviewEdit.Move(feature, stock, fit, side, 0.7)))
        assertNull(previews.refit(PreviewEdit.Draft(feature, stock, fit, setOf(top), 0.1, Frame.WORLD)))
        assertEquals(0, previews.attempts)
        val later = PreviewEdit.Move(FeatureId("F3"), stock, fit, side, 0.7)
        previews.made(later, Shells.moveFace(stock, side, 0.7, fit).orThrow())
        assertNull(previews.refit(later))
        assertNotNull(previews.refit(PreviewEdit.Move(feature, stock, fit, top, 0.7)))
    }

    @Test
    fun theDraftKeepsItsOriginalSelectionAndNeutralFrame() {
        val stock = box()
        val sides = mutableSetOf(FaceName("box.side0"), FaceName("box.side1"))
        val picked = sides.toSet()
        val previews = DragRefits()
        val angle = atan(0.1)
        val edit = PreviewEdit.Draft(feature, stock, fit, sides, angle, Frame.WORLD)
        previews.made(edit, Shells.draft(stock, sides, angle, Frame.WORLD, fit).orThrow())
        sides.remove(sides.last())
        fun request(faces: Set<FaceName>, frame: Frame) = PreviewEdit.Draft(feature, stock, fit, faces, angle * 2, frame)
        assertNull(previews.refit(request(sides, Frame.WORLD)))
        assertNull(previews.refit(request(picked, Frame.WORLD.copy(origin = Vec3.Z))))
        assertEquals(0, previews.attempts)
        assertNotNull(previews.refit(request(picked, Frame.WORLD)))
    }
}
