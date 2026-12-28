package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Torus
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FaceFilletOrderTest {
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val top = FaceReference("F1.top")
    private val round = BlendFeature(emptyList(), "2 mm", faces = listOf(top))
    private val hole = ExtrudeFeature(
        ProfileDefinition.Circle("5 mm"),
        "-30 mm",
        origin = listOf("20 mm", "15 mm", "25 mm"),
        operation = Operation.Cut(),
    )

    @Test
    fun onlyAHoleAboveTheFaceFilletGetsARoundedLip() {
        val evaluator = Evaluator()
        fun volume(part: Part, order: List<String>, lips: Int): Double {
            val result = evaluator.evaluate(part)
            assertEquals(emptyList(), result.problems)
            assertEquals(order, result.order.map { it.value })
            val body = result.solids.values.single()
            assertEquals(emptyList(), BodyCheck.findings(body))
            assertEquals(lips, body.faces.count { it.surface is Torus })
            return MassProperties.of(body).volume
        }
        val rounded = Part().adding("plate", plate).first.adding("rim", round).first
        val before = volume(rounded, listOf("F1", "F2"), 0)
        val (drilled, cut) = rounded.adding("hole", hole)
        val sharp = volume(drilled, listOf("F1", "F2", "F3"), 0)
        assertEquals(before - PI * 5 * 5 * 20, sharp, 1e-6)
        val above = drilled.updating(FeatureId("F2")) { it.copy(priority = 2) }
        val blended = volume(above, listOf("F1", "F3", "F2"), 1)
        assertTrue(blended < sharp)
        val below = above.updating(cut) { it.copy(priority = 3) }
        assertEquals(sharp, volume(below, listOf("F1", "F2", "F3"), 0), 1e-6)
    }

    @Test
    fun anEdgePickLeavesTheCutFreeToForkItsFillet() {
        val edge = EdgeReference(top, FaceReference("F1.side0"))
        val block = Part().adding("plate", plate).first
        val picked = block.adding("edge", BlendFeature(listOf(edge), "2 mm")).first
        assertEquals(0, picked.adding("hole", hole).first.features.last().priority)
        val rounded = block.adding("rim", round, priority = 4).first
        assertEquals(5, rounded.adding("hole", hole).first.features.last().priority)
        assertEquals(3, rounded.adding("hole", hole, priority = 3).first.features.last().priority)
    }

    @Test
    fun addingTheCutDoesNotReadOtherElementsAgain() {
        for (count in listOf(10, 1000)) {
            var reads = 0
            val elements = object : AbstractList<Element>() {
                override val size = count

                override fun get(index: Int): Element {
                    reads++
                    return Element(ElementId("E${index + 1}"), "other")
                }
            }
            val rounded = Part(elements = elements).adding("plate", plate).first.adding("rim", round).first
            val before = reads
            val (drilled, _) = rounded.adding("hole", hole)
            assertEquals(1, drilled.features.last().priority)
            assertEquals(0, reads - before)
        }
    }
}
