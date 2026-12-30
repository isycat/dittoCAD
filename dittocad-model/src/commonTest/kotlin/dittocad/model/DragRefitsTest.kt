package dittocad.model

import dittocad.exchange.archive.PackedText
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.numbers
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.DraftFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.document.locatingIn
import dittocad.model.evaluation.DragRefits
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.PreviewEdit
import dittocad.model.evaluation.PreviewRun
import dittocad.model.evaluation.RefitProofs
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
        val refits = RefitProofs()
        val evaluator = Evaluator(previews = refits)
        val shown = values.mapIndexed { index, part ->
            evaluator.passing(part).also { assertEquals(index >= 2, it.provisional) }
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
    fun aFilesFlatFaceMovesByItsLocationWithoutAnExtension() {
        val step = StepExport.write("block", listOf(StepSolid("block", box())), "")
        val file = ImportedFeature("block.step", PackedText.of(step), Transform.IDENTITY.numbers())
        val (base, block) = Part().adding("block", file)
        val top = FaceReference("${block.value}/box.top")
        fun lifted(z: String) = base.locatingIn(block, listOf(FaceLocation(top, listOf("0 mm", "0 mm", z), BodyId.of(block))))
        val refits = DragRefits()
        val evaluator = Evaluator(previews = refits)
        val first = lifted("0.25 mm")
        assertFalse(evaluator.passing(first).provisional)
        assertFalse(evaluator.passing(lifted("0.375 mm")).provisional)
        val last = lifted("0.5 mm")
        val preview = evaluator.passing(last)
        assertFalse(preview.provisional)
        assertEquals(0, refits.starts)
        assertEquals(0, refits.attempts)
        assertEquals(1, last.features.size)
        evaluator.endPreview()
        val settled = evaluator.evaluate(last)
        assertFalse(settled.provisional)
        assertEquals(emptyList(), settled.problems)
        samePart(Evaluator().evaluate(last).solid(block), preview.solid(block))
        samePart(settled.solid(block), preview.solid(block))
        assertEquals(135.0, preview.solid(block).properties.volume, fit.linear)
    }

    @Test
    fun onlyAFlatFacesNormalLocationUsesItsRecipe() {
        val stock = box()
        val face = stock.faces.single { it.name == top }
        val refits = RefitProofs()
        fun shifted(by: Vec3) = PreviewRun(refits).also { it.step(feature, fit).shift(stock, face, by) }
        assertFalse(shifted(Vec3.Z * 0.25).provisional)
        assertFalse(shifted(Vec3.X + Vec3.Z).provisional)
        assertNull(refits.refit(PreviewEdit.Move(feature, stock, fit, top, 0.25)))
        assertFalse(shifted(Vec3.Z * 0.375).provisional)
        assertTrue(shifted(Vec3.Z * 0.5).provisional)
        assertEquals(2, refits.attempts)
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
        val evaluator = Evaluator(previews = RefitProofs())
        assertFalse(evaluator.passing(part).provisional)
        assertFalse(evaluator.passing(changed(2)).provisional)
        val next = changed(3)
        val shown = evaluator.passing(next)
        assertTrue(shown.provisional)
        val fresh = Evaluator().evaluate(next)
        listOf(evaluator.lending().evaluate(next), evaluator.evaluate(next)).forEach { result ->
            assertFalse(result.provisional)
            assertNotSame(shown.solid(block), result.solid(block))
            samePart(fresh.solid(block), result.solid(block))
        }
        assertTrue(evaluator.passing(changed(4)).provisional)
        evaluator.endPreview()
        assertFalse(evaluator.passing(changed(5)).provisional)
    }

    private fun assertNearVolume(made: Body, by: Double) {
        assertEquals(6.0 * 5.0 * (4.0 + by), made.properties.volume, fit.linear)
    }

    @Test
    fun onlyAnotherDistanceOfTheSamePullCanConfirmANewWall() {
        val outline = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(6.0, 0.0), Vec2(6.0, 5.0), Vec2(3.0, 5.0), Vec2(0.0, 5.0)),
        )
        val stock = Solids.extrude(outline, Frame.WORLD, 4.0, "wall").orThrow()
        val face = assertNotNull(stock.faceCalled(FaceName("wall.side2")))
        val previews = DragRefits()
        fun step(by: Double, id: FeatureId = feature): Boolean {
            val run = PreviewRun(previews)
            val actual = assertNotNull(run.step(id, fit).shift(stock, face, Vec3.Y * by)).orThrow()
            val full = Shells.shiftFace(stock, face.name, Vec3.Y * by, fit).orThrow()
            assertEquals(full.properties.volume, actual.properties.volume, fit.linear)
            assertEquals(full.faces.map { it.name }, actual.faces.map { it.name })
            return run.provisional
        }
        assertFalse(step(0.25))
        assertFalse(step(0.25))
        assertFalse(step(0.4, FeatureId("F3")))
        assertFalse(step(0.5))
        assertEquals(1, previews.attempts)
        assertTrue(step(0.75))
        assertEquals(2, previews.attempts)
        assertFalse(step(0.125))
        assertFalse(step(1.0))
        assertEquals(3, previews.attempts)
        previews.endGesture()
        assertFalse(step(0.25))
        previews.endGesture()
        assertFalse(step(0.5))
        assertFalse(step(0.75))
        assertTrue(step(1.0))
    }

    @Test
    fun oneClosedFaceEndsAllAttemptsUntilRelease() {
        val stock = box()
        val previews = RefitProofs()
        fun step(by: Double) = PreviewRun(previews).also {
            val result = it.step(feature, fit).move(stock, top, by)
            if (by > 0) assertNearVolume(result.orThrow(), by)
        }
        assertFalse(step(0.5).provisional)
        assertFalse(step(0.6).provisional)
        assertFalse(step(-4.0).provisional)
        for (index in 1..10) assertFalse(step(index / 20.0).provisional)
        assertEquals(2, previews.attempts)
        previews.endGesture()
        assertFalse(step(0.5).provisional)
        assertFalse(step(0.6).provisional)
        assertTrue(step(0.7).provisional)
        assertEquals(2, previews.attempts)
    }

    @Test
    fun aRefitBelongsToOneBodyAndOnePickAtOneTolerance() {
        val stock = box()
        val previews = RefitProofs()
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
        val next = PreviewEdit.Move(feature, stock, fit, top, 0.6)
        previews.made(next, Shells.moveFace(stock, top, 0.6, fit).orThrow())
        assertNotNull(previews.refit(PreviewEdit.Move(feature, stock, fit, top, 0.7)))
    }

    @Test
    fun aSecondFullResultThatDiffersEndsRefitsUntilRelease() {
        val stock = box()
        val previews = RefitProofs()
        fun edit(by: Double) = PreviewEdit.Move(feature, stock, fit, top, by)
        previews.made(edit(0.25), Shells.moveFace(stock, top, 0.25, fit).orThrow())
        val changed = Solids.box(Vec3(6.5, 5.0, 4.5), "box").orThrow()
        previews.made(edit(0.5), changed)
        assertNull(previews.refit(edit(0.75)))
        previews.made(edit(0.75), Shells.moveFace(stock, top, 0.75, fit).orThrow())
        assertNull(previews.refit(edit(1.0)))
        assertEquals(1, previews.attempts)
    }

    @Test
    fun aChangedSourceAfterAPauseNeedsItsOwnProof() {
        val previews = RefitProofs()
        fun step(body: Body, by: Double) = PreviewRun(previews).also {
            it.step(feature, fit).move(body, top, by).orThrow()
        }
        val stock = box()
        assertFalse(step(stock, 0.25).provisional)
        assertFalse(step(stock, 0.5).provisional)
        assertTrue(step(stock, 0.75).provisional)
        val changed = box()
        assertFalse(step(changed, 0.75).provisional)
        assertFalse(step(changed, 1.0).provisional)
        assertTrue(step(changed, 1.25).provisional)
        assertFalse(step(changed, -0.5).provisional)
    }

    @Test
    fun theDraftKeepsItsOriginalSelectionAndNeutralFrame() {
        val stock = box()
        val sides = mutableSetOf(FaceName("box.side0"), FaceName("box.side1"))
        val picked = sides.toSet()
        val previews = RefitProofs()
        val angle = atan(0.1)
        val edit = PreviewEdit.Draft(feature, stock, fit, sides, angle, Frame.WORLD)
        previews.made(edit, Shells.draft(stock, sides, angle, Frame.WORLD, fit).orThrow())
        sides.remove(sides.last())
        fun request(faces: Set<FaceName>, frame: Frame) = PreviewEdit.Draft(feature, stock, fit, faces, angle * 2, frame)
        assertNull(previews.refit(request(sides, Frame.WORLD)))
        assertNull(previews.refit(request(picked, Frame.WORLD.copy(origin = Vec3.Z))))
        assertEquals(0, previews.attempts)
        val second = PreviewEdit.Draft(feature, stock, fit, picked, atan(0.15), Frame.WORLD)
        previews.made(second, Shells.draft(stock, picked, second.angle, Frame.WORLD, fit).orThrow())
        assertNotNull(previews.refit(request(picked, Frame.WORLD)))
    }
}
