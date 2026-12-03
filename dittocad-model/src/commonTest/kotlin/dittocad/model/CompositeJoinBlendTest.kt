package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.Body
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.compositeUnions
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Outside its edit context a composite is one solid: a chamfer or fillet made from outside on an edge where two of its
 * blocks meet goes after the composite, not into it, works, and makes the same solid at every rebuild; the composite's
 * blocks are added together once per rebuild.
 */
class CompositeJoinBlendTest {
    /** A composite of two 40 by 20 by 20 blocks, the second 10 mm along x and turned 30 degrees about z across the first. */
    private val composite: Part = run {
        val (withElement, pair) = Part().addingElement("pair")
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "20 mm")
        val (withA, _) = withElement.adding("a", block, element = pair)
        val (withB, b) = withA.adding("b", block.copy(origin = listOf("10 mm", "0 mm", "0 mm")), element = pair)
        withB.updating(b) { it.located(it.location, listOf("0 deg", "0 deg", "30 deg"), it.origin) }
    }

    /** Each edge of [body] where a face of the first block meets one of the second, named by its two faces. */
    private fun joinsOf(body: Body): List<EdgeReference> = body.edges.mapNotNull { edge ->
        body.faces.filter { edge in it.edges }.takeIf { faces -> faces.map { makerOf(it.name).value }.toSet() == setOf("F1", "F2") }
            ?.map { FaceReference(it.name.value) }?.sortedBy { it.value }?.let { (a, b) -> EdgeReference(a, b) }
    }

    /** [composite] with a blend of [shape] on [edge], made where a command made from outside the composite puts it. */
    private fun blendedOn(edge: EdgeReference, shape: BlendShape, size: String = "2 mm"): Part {
        val blend = BlendFeature(listOf(edge), size, shape)
        val level = composite.levelFor(blend, null, Evaluator().evaluate(composite))
        assertEquals(null, level, "made from outside, it goes after the composite, not into it")
        return composite.adding("round", blend, element = level).first
    }

    private fun summary(body: Body) = MassProperties.of(body).volume to body.faces.map { it.name.value }.sorted()

    @Test
    fun aChamferAndAFilletOnEachJoinWorkAndEveryRebuildMakesTheSameSolid() {
        val joins = joinsOf(Evaluator().evaluate(composite).solids.values.single())
        assertTrue(joins.isNotEmpty(), "the blocks meet along edges of the one solid")
        val whole = MassProperties.of(Evaluator().evaluate(composite).solids.values.single()).volume
        joins.forEach { edge ->
            BlendShape.entries.forEach { shape ->
                val part = blendedOn(edge, shape)
                val made = (1..REBUILDS).map {
                    val evaluation = Evaluator().evaluate(part)
                    assertEquals(emptyList(), evaluation.problems.map { it.message }, "$shape on $edge")
                    val body = evaluation.solids.values.single()
                    assertEquals(emptyList(), BodyCheck.findings(body), "$shape on $edge leaves a sound solid")
                    summary(body)
                }
                // Off a convex join, onto a concave one, where the blend fills the corner.
                assertTrue(kotlin.math.abs(made.first().first - whole) > 1e-6, "$shape on $edge changes the solid")
                assertEquals(1, made.distinct().size, "$shape on $edge: every rebuild makes the same solid, faces named alike")
            }
        }
    }

    @Test
    fun theBlocksAreAddedTogetherOncePerRebuildWhateverIsBlendedAfter() {
        val edge = joinsOf(Evaluator().evaluate(composite).solids.values.single()).first()
        val part = blendedOn(edge, BlendShape.CHAMFER)
        val before = compositeUnions
        Evaluator().evaluate(part)
        assertEquals(1, compositeUnions - before, "a rebuild from scratch adds the two blocks together once")
        val evaluator = Evaluator()
        evaluator.evaluate(part)
        val resized = part.updating(FeatureId("F3")) { it.copy(definition = (it.definition as BlendFeature).copy(size = "3 mm")) }
        val again = compositeUnions
        evaluator.evaluate(resized)
        val unions = compositeUnions - again
        assertTrue(unions <= 1, "the chamfer resized, the rebuild adds them together once at most: $unions")
    }

    private companion object {
        const val REBUILDS = 3
    }
}
