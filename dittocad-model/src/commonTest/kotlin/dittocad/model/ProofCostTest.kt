package dittocad.model

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.DragRefits
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.PreviewRun
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ProofCostTest {
    private val fit = Tolerance.DEFAULT
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")

    @Test
    fun aSimplePullNeitherPreparesNorChecksARecipe() {
        fun work(count: Int): Int {
            val others = (1..count).fold(Part()) { part, index ->
                part.adding("other $index", plate.copy(origin = listOf("${index * 50} mm", "0 mm", "0 mm"))).first
            }
            val (base, block) = others.adding("plate", plate)
            fun lift(by: Int) = FaceMoveFeature(FaceReference("${block.value}.top"), "$by mm")
            val (first, move) = base.adding("move", lift(1))
            val refits = DragRefits()
            val evaluator = Evaluator(previews = refits)
            fun passing(part: Part) = assertNotNull(evaluator.evaluate(part, passing = true) { false }).also {
                assertEquals(emptyList(), it.problems)
                assertFalse(it.provisional)
            }
            val original = passing(first)
            val start = evaluator.computations
            val other = BodyId("F1")
            listOf(2, 3).forEach { by ->
                val part = first.updating(move) { it.copy(definition = lift(by)) }
                val shown = passing(part)
                assertSame(original.bodies.getValue(other), shown.bodies.getValue(other))
                val actual = shown.solids.getValue(BodyId.of(block))
                val expected = Evaluator().evaluate(part).solids.getValue(BodyId.of(block))
                assertEquals(expected.properties.volume, actual.properties.volume, fit.linear)
                assertEquals(expected.faces.map { it.name }, actual.faces.map { it.name })
                assertEquals(40.0 * 30.0 * (20.0 + by), actual.properties.volume, fit.linear)
            }
            assertEquals(0, refits.starts)
            assertEquals(0, refits.attempts)
            return evaluator.computations - start
        }
        assertEquals(2, work(10))
        assertEquals(2, work(1_000))
    }

    private val feature = FeatureId("F2")
    private val wall = FaceName("angle.side1")

    private fun angle(): Body {
        val outline = Profile.polygon(
            listOf(Vec2(0.0, 0.0), Vec2(6.0, 0.0), Vec2(6.0, 3.0), Vec2(4.0, 3.0), Vec2(4.0, 5.0), Vec2(0.0, 5.0)),
        )
        return Solids.extrude(outline, Frame.WORLD, 3.0, "angle").orThrow()
    }

    private fun DragRefits.shift(stock: Body, by: Double, id: FeatureId = feature): Boolean {
        val run = PreviewRun(this)
        val face = assertNotNull(stock.faceCalled(wall))
        val shown = assertNotNull(run.step(id, fit).shift(stock, face, Vec3.X * by)).orThrow()
        val expected = Shells.shiftFace(stock, wall, Vec3.X * by, fit).orThrow()
        assertEquals(expected.properties.volume, shown.properties.volume, fit.linear)
        assertEquals(expected.faces.map { it.name to it.origins }, shown.faces.map { it.name to it.origins })
        return run.provisional
    }

    @Test
    fun losingAStepCanStartAProofAfterSimpleMoves() {
        val refits = DragRefits()
        val simple = Solids.box(Vec3(6.0, 5.0, 3.0), "angle").orThrow()
        val stock = angle()
        assertFalse(refits.shift(simple, 0.25))
        assertEquals(0, refits.starts)
        assertFalse(refits.shift(stock, -2.25))
        assertFalse(refits.shift(simple, 0.5, FeatureId("F3")))
        assertFalse(refits.shift(stock, -2.5))
        assertTrue(refits.shift(stock, -2.75))
        assertEquals(1, refits.starts)
        assertEquals(2, refits.attempts)
    }

    @Test
    fun aSimpleReplacementCannotConfirmAnOldCandidate() {
        val refits = DragRefits()
        val simple = Solids.box(Vec3(6.0, 5.0, 3.0), "angle").orThrow()
        val stock = angle()
        assertFalse(refits.shift(stock, -2.25))
        assertFalse(refits.shift(simple, 0.5))
        assertFalse(refits.shift(stock, -2.5))
        assertEquals(0, refits.attempts)
        assertEquals(2, refits.starts)
    }
}
