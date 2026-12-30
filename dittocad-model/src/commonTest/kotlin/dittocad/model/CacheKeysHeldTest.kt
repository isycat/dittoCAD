package dittocad.model

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.Evaluator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Evaluation cache keys stay fixed-length digests regardless of how large a sketch, feature definition or composite
 * element is: writing definitions and sketches out whole as text held ~20 MB of cache-key text on the RC buggy.
 */
class CacheKeysHeldTest {
    private fun polygonSketch(sides: Int, radius: Double = 20.0): SketchDefinition {
        val points = (0 until sides).map { i ->
            val angle = 2.0 * PI * i / sides
            SketchPoint(SketchPointId("P${i + 1}"), radius * cos(angle), radius * sin(angle))
        }
        val curves = points.indices.map { i ->
            SketchCurve.Line(SketchCurveId("C${points.size + i + 1}"), points[i].id, points[(i + 1) % points.size].id)
        }
        return SketchDefinition(points = points, curves = curves, nextId = 2 * points.size + 1)
    }

    private fun partWithSketchAndBlocks(sides: Int, blocks: Int): Part {
        val (withElement, element) = Part(name = "part").addingElement("group")
        val (withSketch, sketchId) = withElement.adding("sketch", SketchFeature(polygonSketch(sides)), element = element)
        val (withExtrude, _) = withSketch.adding("pad", ExtrudeFeature(ProfileDefinition.Sketched(sketchId), "10 mm"), element = element)
        return (0 until blocks).fold(withExtrude) { part, k ->
            part.adding(
                "block$k",
                ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "5 mm", origin = listOf("${k * 20} mm", "40 mm", "0 mm")),
                element = element,
            ).first
        }
    }

    @Test
    fun cacheKeysStayFixedLengthForSmallAndLargeSketchesAndElements() {
        val small = partWithSketchAndBlocks(FEW_SIDES, FEW_BLOCKS)
        val large = partWithSketchAndBlocks(MANY_SIDES, MANY_BLOCKS)
        val smallEval = Evaluator().also { it.evaluate(small) }
        val largeEval = Evaluator().also { it.evaluate(large) }
        val smallKeys = smallEval.allKeptKeys[small.id].orEmpty()
        val largeKeys = largeEval.allKeptKeys[large.id].orEmpty()
        assertTrue(smallKeys.isNotEmpty() && largeKeys.isNotEmpty(), "cache keys recorded")
        val smallMax = smallKeys.maxOf { it.length }
        val largeMax = largeKeys.maxOf { it.length }
        assertTrue(smallMax <= MAX_KEY_CHARS, "small max key $smallMax chars")
        assertTrue(largeMax <= MAX_KEY_CHARS, "large max key $largeMax chars")
        assertTrue(largeMax - smallMax <= ID_SLACK, "key length grew from $smallMax to $largeMax with model size")
    }

    @Test
    fun editingAPointInALargeSketchInvalidatesItsDigestKey() {
        val part = partWithSketchAndBlocks(MANY_SIDES, 0)
        val evaluator = Evaluator()
        val first = evaluator.evaluate(part)
        val beforeComputations = evaluator.computations
        val sketchFeature = part.features.first { it.definition is SketchFeature }
        val sketch = (sketchFeature.definition as SketchFeature).sketch
        val shifted = sketch.copy(
            points = sketch.points.mapIndexed { index, point ->
                if (index == 0) point.copy(x = point.x + 2.0) else point
            },
        )
        val edited = part.copy(
            features = part.features.map { if (it.id == sketchFeature.id) it.copy(definition = SketchFeature(shifted)) else it },
        )
        val second = evaluator.evaluate(edited)
        val fresh = Evaluator().evaluate(edited)
        assertTrue(evaluator.computations > beforeComputations, "edited sketch recomputed")
        assertTrue(first.solids.values.single().properties.volume != second.solids.values.single().properties.volume)
        assertEquals(fresh.solids.values.single().properties.volume, second.solids.values.single().properties.volume, 1e-6)
    }

    private companion object {
        const val FEW_SIDES = 8
        const val MANY_SIDES = 200
        const val FEW_BLOCKS = 2
        const val MANY_BLOCKS = 20
        const val MAX_KEY_CHARS = 180
        const val ID_SLACK = 8
    }
}
