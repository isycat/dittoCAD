package dittocad.ui

import dittocad.kernel.geometry.Tolerance
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.DragRefits
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame

class GestureRefitsTest {
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("12 mm", "10 mm"), "6 mm")

    private fun work(count: Int): Int {
        val others = (1..count).fold(Part()) { part, index ->
            part.adding("other $index", plate.copy(origin = listOf("${index * 20} mm", "0 mm", "0 mm"))).first
        }
        val (stock, block) = others.adding("block", plate)
        val edge = EdgeReference(FaceReference("${block.value}.top"), FaceReference("${block.value}.side0"))
        val round = BlendFeature(listOf(edge), "1 mm")
        val (start, row) = stock.adding("round", round)
        val refits = DragRefits()
        val gestures = GestureRefits(refits)
        val evaluator = Evaluator(previews = gestures)
        fun part(radius: Int) = start.updating(row) { it.copy(definition = round.copy(size = "$radius mm")) }
        fun step(drag: Int?, radius: Int, full: Boolean = false) = Document.of(part(radius)).let { document ->
            gestures.begin(drag, document, full)
            evaluator.evaluate(document, start.id, passing = drag != null).also {
                assertEquals(emptyList(), it.problems)
                assertFalse(it.provisional)
            }
        }
        assertNull(gestures.activeDrag)
        val initial = step(1, 1)
        assertSame(refits, gestures.activeDrag)
        assertEquals(0, refits.volumesExamined)
        step(1, 2)
        val examined = refits.volumesExamined
        assertEquals(count + 1, examined)
        val shown = step(1, 3)
        val reads = refits.volumesExamined - examined
        assertEquals(1, reads)
        val untouched = BodyId("F1")
        assertSame(initial.bodies.getValue(untouched), shown.bodies.getValue(untouched))
        val id = BodyId.of(block)
        val expected = Evaluator().evaluate(part(3)).bodies.getValue(id).solid
        val actual = shown.bodies.getValue(id).solid
        assertEquals(expected.properties.volume, actual.properties.volume, Tolerance.DEFAULT.linear)
        assertEquals(expected.properties.area, actual.properties.area, Tolerance.DEFAULT.linear)
        assertEquals(expected.faces.map { it.name }, actual.faces.map { it.name })
        step(1, 4, full = true)
        assertNull(gestures.activeDrag)
        assertEquals(examined + reads, refits.volumesExamined)
        step(null, 4)
        assertNull(gestures.activeDrag)
        assertEquals(0, refits.volumesExamined)
        return reads
    }

    @Test
    fun aDirectFilletReadsOneVolumeThroughTheGestureProvider() {
        assertEquals(work(10), work(1_000))
    }
}
