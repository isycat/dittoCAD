package dittocad.model

import dittocad.exchange.step.Colour
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Material
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class VolumeEditWorkTest {
    private val first = FeatureId("F1")
    private val paint = Material(Colour(120, 130, 140))

    private fun block(at: Int, height: Int) =
        ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "$height mm", origin = listOf("${at * 20} mm", "0 mm", "0 mm"))

    private fun blocks(count: Int, inside: Boolean): Part {
        val (part, element) = Part().addingElement("blocks", joined = false)
        return (0 until count).fold(if (inside) part else Part()) { made, at ->
            made.adding("block $at", block(at, 10), element = element.takeIf { inside }).first
        }
    }

    @Test
    fun anElementWritesOnlyTheVolumeEditedInPlace() {
        fun writes(count: Int): Long {
            val part = blocks(count, inside = true)
            val evaluator = Evaluator()
            val before = evaluator.evaluate(part)
            val start = evaluator.elementWrites
            val changed = part.updating(first) { it.copy(definition = block(0, 12)) }
            val made = checkNotNull(evaluator.evaluate(changed, passing = true) { false })
            val fresh = Evaluator().evaluate(changed)
            assertEquals(emptyList(), made.problems)
            assertEquals(fresh.bodies.mapValues { it.value.bounds }, made.bodies.mapValues { it.value.bounds })
            assertEquals(fresh.outcomes, made.outcomes)
            val own = made.elementBodies.values.single()
            assertEquals(count, own.size)
            assertSame(made.bodies.getValue(BodyId.of(first)), own.getValue(BodyId.of(first)))
            before.bodies.forEach { (id, volume) -> if (id.creator != first) assertSame(volume, own[id]) }
            val next = changed.updating(first) { it.copy(definition = block(0, 15)) }
            val settled = evaluator.evaluate(next)
            val initial = fresh.bodies.getValue(BodyId.of(first)).bounds
            assertTrue(settled.bodies.getValue(BodyId.of(first)).bounds.max.z > initial.max.z)
            assertEquals(initial, own.getValue(BodyId.of(first)).bounds)
            return evaluator.elementWrites - start
        }
        val few = writes(10)
        assertEquals(2L, few)
        assertEquals(few, writes(1_000))
    }

    @Test
    fun eachStepColoursOnlyTheChangedVolumeAsOnOpening() {
        fun work(count: Int): Long {
            val part = blocks(count, inside = false).updating(FeatureId("F2")) { it.copy(material = paint) }
            val evaluator = Evaluator()
            val before = evaluator.evaluate(part)
            val face = before.solids.getValue(BodyId.of(first)).faces.first().name
            val painted = part.updating(first) { it.copy(faceMaterials = mapOf(face.value to paint)) }
            evaluator.evaluate(painted)
            val start = evaluator.volumesColoured
            val taller = painted.updating(first) { it.copy(definition = block(0, 12)) }
            val cleared = taller.updating(first) { it.copy(faceMaterials = emptyMap()) }
            listOf(taller, cleared, painted).forEach { edited ->
                val made = evaluator.evaluate(edited)
                val fresh = Evaluator().evaluate(edited)
                assertEquals(fresh.materials, made.materials)
                assertEquals(fresh.givenColours, made.givenColours)
                assertSame(before.materials.getValue(BodyId("F2")), made.materials.getValue(BodyId("F2")))
            }
            return evaluator.volumesColoured - start
        }
        val few = work(10)
        assertEquals(3L, few)
        assertEquals(few, work(1_000))
    }
}
