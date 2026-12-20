package dittocad.model

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.EdgeChains
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeChain
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Moving a feature in the list makes what building the features in that order makes (regression case 642): a corner round
 * dragged above a fillet of a whole loop adds the edges it makes to that loop, as picking the loop after the round would
 * have; dragged below it again, the loop is the one picked on the sharp corner. The same holds for an edit of a feature
 * before the loop and for one put in before it.
 */
class ChainReorderTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val top = FaceReference("F1.top")
    private val upright = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.side1"))
    private val otherUpright = EdgeReference(FaceReference("F1.side2"), FaceReference("F1.side3"))
    private val topEdge = EdgeReference(FaceReference("F1.side0"), top)

    private fun Part.with(name: String, definition: FeatureDefinition, priority: Int) = adding(name, definition, priority).first

    /** The chain a double click on [edge] picks on [part] as it is, round [along], as the viewport picks it. */
    private fun Part.chainPicked(edge: EdgeReference, along: FaceReference): EdgeChain {
        val body = only(Evaluator().evaluate(this))
        val start = body.edges.first { piece -> namesOf(body, piece) == setOf(edge.first.value, edge.second.value) }
        val face = body.faces.first { FaceName(along.value) in it.origins && start in it.edges }
        val chain = EdgeChains.chainOf(body.faces, start, face)
        val picked = listOf(start) + (chain - start)
        return EdgeChain(
            picked.map { piece ->
                namesOf(body, piece).sorted().let { EdgeReference(FaceReference(it[0]), FaceReference(it[1])) }
            },
            along,
        )
    }

    private fun namesOf(body: Body, edge: dittocad.kernel.topology.Edge) = body.faces.filter {
        edge in it.edges
    }.map { it.name.value }.toSet()

    private fun only(evaluation: Evaluation): Body {
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        return evaluation.solids.values.single()
    }

    /** That [moved] makes what [built] does: the same faces, by name, and the same volume and area. */
    private fun assertSame(built: Part, moved: Part) {
        val one = only(Evaluator().evaluate(built))
        val other = only(Evaluator().evaluate(moved))
        assertEquals(one.faces.map { it.name.value }.sorted(), other.faces.map { it.name.value }.sorted(), "faces")
        assertClose(one.properties.volume, other.properties.volume, "volume")
        assertClose(one.properties.area, other.properties.area, "area")
    }

    private fun assertClose(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * abs(expected), "$what: expected $expected, was $actual")

    /**
     * [part] with its last feature, a blend, given the chain [edge] is in round [along] as picked on [part] when
     * features [absent] were not there (suppressed), as when the blend was made before them.
     */
    private fun loopPicked(part: Part, edge: EdgeReference, along: FaceReference, vararg absent: String): Part {
        val loop = part.features.last()
        val then = part.copy(
            features = part.features.filter { it.id != loop.id }.map { if (it.name in absent) it.copy(suppressed = true) else it },
        )
        val chain = then.chainPicked(edge, along)
        return part.updating(loop.id) { it.copy(definition = (it.definition as BlendFeature).copy(chains = listOf(chain))) }
    }

    private fun chainOf(part: Part) = (part.features.last().definition as BlendFeature).chains.single()

    private fun loop(size: String) = BlendFeature(emptyList(), size, chains = listOf(EdgeChain(listOf(topEdge), top)))

    @Test
    fun aCornerRoundDraggedAboveALoopFilletRoundsTheLoopAsBuiltInThatOrder() {
        val part = Part().with("block", block, 0).with("corner", BlendFeature(listOf(upright), "5 mm"), 1).with("loop", loop("2 mm"), 2)
        // Made in that order: the loop picked on what the round left.
        val built = loopPicked(part, topEdge, top)
        // The loop made first, on the sharp corner, then the round dragged above it.
        val moved = loopPicked(part, topEdge, top, "corner")
        assertEquals(chainOf(moved).edges.size + 1, chainOf(built).edges.size, "the round adds an edge to the loop")
        assertSame(built, moved)
        // The loop as frozen edges, as blends kept it before, misses the edge the round makes, yet the fillets meet as
        // they do picked as a chain: built on no face of each other, they are made together.
        val frozen = part.updating(part.features.last().id) { it.copy(definition = BlendFeature(chainOf(moved).edges, "2 mm")) }
        assertEquals(only(Evaluator().evaluate(built)).properties.volume, only(Evaluator().evaluate(frozen)).properties.volume, 1e-9)
    }

    @Test
    fun aCornerRoundDraggedBelowALoopFilletLeavesTheLoopAsPickedOnTheSharpCorner() {
        val part = Part().with("block", block, 0).with("corner", BlendFeature(listOf(upright), "5 mm"), 1).with("loop", loop("2 mm"), 2)
        // The loop picked after the round, then the round dragged below it.
        val moved = loopPicked(part, topEdge, top).let { picked -> picked.updating(picked.features[1].id) { it.copy(priority = 3) } }
        val built = loopPicked(part, topEdge, top, "corner").let { picked ->
            picked.updating(picked.features[1].id) { it.copy(priority = 3) }
        }
        assertEquals(listOf("F1", "F3", "F2"), Evaluator().evaluate(moved).order.map { it.value }, "the round may go after the loop")
        assertSame(built, moved)
    }

    @Test
    fun anEditOfTheRoundBeforeALoopRoundsTheLoopAsBuiltWithTheEdit() {
        val part = Part().with("block", block, 0).with("corner", BlendFeature(listOf(upright), "5 mm"), 1).with("loop", loop("2 mm"), 2)
        val corner = part.features[1].id
        val edited = loopPicked(part, topEdge, top).updating(corner) { it.copy(definition = BlendFeature(listOf(upright), "9 mm")) }
        val built = loopPicked(part.updating(corner) { it.copy(definition = BlendFeature(listOf(upright), "9 mm")) }, topEdge, top)
        assertSame(built, edited)
    }

    @Test
    fun aBevelPutInBeforeALoopBevelsTheLoopAsBuiltWithIt() {
        val part = Part().with("block", block, 0).with("corner", BlendFeature(listOf(upright), "5 mm"), 1)
            .with("bevel", BlendFeature(listOf(otherUpright), "4 mm", BlendShape.CHAMFER), 2).with("loop", loop("2 mm"), 3)
        val inserted = loopPicked(part, topEdge, top, "bevel")
        val built = loopPicked(part, topEdge, top)
        assertSame(built, inserted)
    }

    @Test
    fun aCornerRoundDraggedAboveAFilletOfAShelledRimRoundsTheRimAsBuiltInThatOrder() {
        // The reference tray: a shelled block, a round of one outside corner, the rim's outside loop rounded.
        val part = Part().with("block", block, 0).with("shell", ShellFeature("2 mm", open = listOf(top)), 1)
            .with("corner", BlendFeature(listOf(upright), "4 mm"), 2).with("rim", loop("0.8 mm"), 3)
        val built = loopPicked(part, topEdge, top)
        val moved = loopPicked(part, topEdge, top, "corner")
        assertEquals(chainOf(moved).edges.size + 1, chainOf(built).edges.size, "the round adds an edge to the rim")
        assertSame(built, moved)
    }
}
