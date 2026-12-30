package dittocad.model

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.MoveWork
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
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.DragRefits
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.PreviewEdit
import dittocad.model.evaluation.PreviewRun
import dittocad.model.evaluation.RefitProofs
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DraftSecondStepTest {
    private val fit = Tolerance.DEFAULT
    private val feature = FeatureId("F2")
    private val top = setOf(FaceName("plate.top"))
    private val angle = PI / 60
    private val neutral = Frame.fromZ(Vec3(30.0, 0.0, 6.0), Vec3(1.0, 0.0, 1.0).normalized())

    private fun pocketed(): Body {
        val plate = Solids.box(Vec3(30.0, 10.0, 6.0), "plate").orThrow()
        val at = Frame(Vec3(1.0, 1.0, 1.0), Vec3.X, Vec3.Y)
        val pocket = Solids.box(Vec3(8.0, 8.0, 6.0), "pocket", at).orThrow()
        return Booleans.subtract(plate, pocket).orThrow()
    }

    private fun samePart(expected: Body, shown: Body) {
        assertEquals(expected.properties.volume, shown.properties.volume, fit.linear)
        assertEquals(expected.faces.map { it.name to it.origins }, shown.faces.map { it.name to it.origins })
        assertEquals(expected.faces.map { it.edges.size }, shown.faces.map { it.edges.size })
    }

    @Test
    fun aDraftPastThePocketProvesTheSecondAngleWithoutCuttingAgain() {
        val stock = pocketed()
        val previews = DragRefits()
        fun step(factor: Double, provisional: Boolean): Body {
            val run = PreviewRun(previews)
            val shown = run.step(feature, fit).draft(stock, top, angle * factor, neutral).orThrow()
            assertEquals(provisional, run.provisional)
            return shown
        }
        step(1.0, false)
        val cuts = Booleans.runs
        val second = step(1.01, true)
        assertEquals(1, previews.attempts)
        val third = step(1.02, true)
        assertEquals(1, previews.starts)
        assertEquals(2, previews.attempts)
        assertEquals(cuts, Booleans.runs)
        samePart(Shells.draft(stock, top, angle * 1.01, neutral).orThrow(), second)
        samePart(Shells.draft(stock, top, angle * 1.02, neutral).orThrow(), third)
        previews.endGesture()
        assertEquals(0, previews.attempts)
        samePart(third, step(1.02, false))
    }

    @Test
    fun onlyAnotherAngleOfTheOriginalDraftCanProveTheReturn() {
        val stock = pocketed()
        val previews = DragRefits()
        val first = PreviewRun(previews)
        first.step(feature, fit).draft(stock, top, angle, neutral).orThrow()
        val next = angle * 1.01
        val other = setOf(FaceName("plate.side0"))
        assertNull(previews.refit(PreviewEdit.Draft(feature, stock, fit, top, angle, neutral)))
        assertNull(previews.refit(PreviewEdit.Draft(feature, stock, fit, other, next, neutral)))
        assertNull(previews.refit(PreviewEdit.Draft(feature, stock, fit, top, next, Frame.WORLD)))
        assertNull(previews.refit(PreviewEdit.Draft(feature, stock, fit.copy(beside = fit.linear), top, next, neutral)))
        assertNull(previews.refit(PreviewEdit.Draft(feature, Body(stock.faces), fit, top, next, neutral)))
        assertNull(previews.refit(PreviewEdit.Draft(FeatureId("F3"), stock, fit, top, next, neutral)))
        assertEquals(0, previews.attempts)
        assertNotNull(previews.refit(PreviewEdit.Draft(feature, stock, fit, top, next, neutral)))
        assertEquals(1, previews.attempts)
    }

    @Test
    fun twoWallsStillUseTheSecondFullDraftForComparison() {
        val stock = Solids.box(Vec3(6.0, 5.0, 4.0), "box").orThrow()
        val walls = setOf(FaceName("box.side0"), FaceName("box.side1"))
        val previews = RefitProofs()
        fun step(factor: Double) = PreviewRun(previews).also {
            it.step(feature, fit).draft(stock, walls, angle * factor, Frame.WORLD).orThrow()
        }
        assertFalse(step(1.0).provisional)
        assertFalse(step(1.01).provisional)
        assertEquals(1, previews.starts)
        assertEquals(1, previews.attempts)
        assertTrue(step(1.02).provisional)
        assertEquals(2, previews.attempts)
    }

    @Test
    fun provingTheSecondAngleAndReleasingItLeavesOtherBlocksAlone() {
        val counts = listOf(10, 1_000).map { count ->
            val plate = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
            val others = (1..count).fold(Part()) { part, index ->
                part.adding("other $index", plate.copy(origin = listOf("${index * 50} mm", "0 mm", "0 mm"))).first
            }
            val (base, block) = others.adding("plate", plate)
            val draft = DraftFeature(listOf(FaceReference("${block.value}.side0")), "3 deg")
            val (first, edit) = base.adding("draft", draft)
            val next = first.updating(edit) { it.copy(definition = draft.copy(angle = "3.03 deg")) }
            val proofs = RefitProofs()
            val evaluator = Evaluator(previews = proofs)
            val made = assertNotNull(evaluator.evaluate(first, passing = true) { false })
            assertFalse(made.provisional)
            assertEquals(emptyList(), made.problems)
            val start = evaluator.computations
            val begun = MoveWork.begun
            val shown = assertNotNull(evaluator.evaluate(next, passing = true) { false })
            assertTrue(shown.provisional)
            assertEquals(emptyList(), shown.problems)
            assertEquals(1, proofs.attempts)
            assertSame(made.bodies.getValue(BodyId("F1")), shown.bodies.getValue(BodyId("F1")))
            val work = (evaluator.computations - start) to (MoveWork.begun - begun)
            evaluator.endPreview()
            val released = evaluator.evaluate(next)
            assertFalse(released.provisional)
            assertEquals(emptyList(), released.problems)
            val id = BodyId.of(block)
            val full = released.solids.getValue(id)
            val preview = shown.solids.getValue(id)
            assertNotSame(preview, full)
            samePart(full, preview)
            work
        }
        assertTrue(counts.first().first > 0 && counts.first().second > 0)
        assertEquals(counts.first(), counts.last())
    }
}
