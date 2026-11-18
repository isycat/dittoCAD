package dittocad.model

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.EdgeChains
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeChain
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceTurnFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TurnAxis
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Upgrades
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A file from before is made as it made it once it is read and evaluated: a loop of edges a fillet picked before chains
 * were kept is that chain (report 642, "She should not have to redo her fillets"), and a turn about a line in numbers
 * written in the part's coordinates is written in its element's (report 653), each geometry left as it was made.
 */
class UpgradesTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val top = FaceReference("F1.top")
    private val upright = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.side1"))
    private val topEdge = EdgeReference(FaceReference("F1.side0"), top)

    private fun Part.with(name: String, definition: FeatureDefinition, priority: Int) = adding(name, definition, priority).first

    private fun only(evaluation: Evaluation): Body {
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        return evaluation.bodies.values.single()
    }

    private fun namesOf(body: Body, edge: Edge) = body.faces.filter { edge in it.edges }.map { it.name.value }.sorted()

    /** The loop round the block's top as a double click on [part] picks it, its edges by their faces. */
    private fun loopOn(part: Part): List<EdgeReference> {
        val body = only(Evaluator().evaluate(part))
        val start = body.edges.first { namesOf(body, it) == listOf(topEdge.first.value, topEdge.second.value).sorted() }
        val face = body.faces.first { FaceName(top.value) in it.origins && start in it.edges }
        return (listOf(start) + (EdgeChains.chainOf(body.faces, start, face) - start)).map { edge ->
            namesOf(body, edge).let { EdgeReference(FaceReference(it[0]), FaceReference(it[1])) }
        }
    }

    private fun upgraded(part: Part, from: Int) = Upgrades.of(part, Evaluator().evaluate(part), from)

    private fun assertMadeAlike(one: Body, other: Body) {
        assertEquals(one.faces.size, other.faces.size, "faces")
        assertTrue(abs(one.properties.volume - other.properties.volume) <= 1e-9 * one.properties.volume, "volume")
        assertTrue(abs(one.properties.area - other.properties.area) <= 1e-9 * one.properties.area, "area")
    }

    @Test
    fun aLoopPickedBeforeARoundPutAboveItIsTheChainAndRoundsAsBuiltInThatOrder() {
        val sharp = loopOn(Part().with("block", block, 0))
        // As her file holds it: the loop saved as its edges, then a corner round, made later, put above it.
        val saved = Part().with(
            "block",
            block,
            0,
        ).with("loop", BlendFeature(sharp, "2 mm"), 2).with("corner", BlendFeature(listOf(upright), "5 mm"), 1)
        val upgraded = upgraded(saved, 118)
        val loop = upgraded.features[1].definition as BlendFeature
        assertEquals(listOf(EdgeChain(sharp, top)), loop.chains, "the loop is the chain")
        assertEquals(emptyList(), loop.edges)
        // Built in that order: the round, then the loop picked on what it left.
        val rounded = Part().with("block", block, 0).with("corner", BlendFeature(listOf(upright), "5 mm"), 1)
        val built = rounded.with("loop", BlendFeature(emptyList(), "2 mm", chains = listOf(EdgeChain(loopOn(rounded), top))), 2)
        assertMadeAlike(only(Evaluator().evaluate(built)), only(Evaluator().evaluate(upgraded)))
    }

    @Test
    fun edgesThatWereNotAWholeLoopStayAsPicked() {
        val three = loopOn(Part().with("block", block, 0)).take(3)
        val saved = Part().with("block", block, 0).with("edges", BlendFeature(three, "2 mm"), 1)
        assertEquals(saved, upgraded(saved, 118))
        val sharp = loopOn(Part().with("block", block, 0))
        val now = Part().with("block", block, 0).with("loop", BlendFeature(sharp, "2 mm"), 1)
        assertEquals(now, upgraded(now, 119), "picked one by one since chains are kept: as picked")
    }

    /** A block inside an element standing [at], its top turned 10 degrees about the line along X through [through]. */
    private fun turned(at: List<String>, through: List<Double>): Part {
        val (start, element) = Part().addingElement("element 1")
        val (made, id) = start.adding("block", block, element = element)
        val tilt = FaceTurnFeature(FaceReference("$id.top"), TurnAxis.Fixed(through, listOf(1.0, 0.0, 0.0)), "10 deg")
        return made.updating(id) { it.copy(faceTurns = listOf(tilt)) }.let { part ->
            part.copy(elements = part.elements.map { it.copy(location = at) })
        }
    }

    @Test
    fun aTurnWrittenInThePartsCoordinatesIsWrittenInItsElementsAndTurnsAsItWasTurned() {
        val up = listOf("0 mm", "0 mm", "5 mm")
        // Turned with its element 5 mm up, the line was written where it lay in the part: on the top, 25 mm up.
        val saved = turned(up, listOf(0.0, 10.0, 25.0))
        val upgraded = upgraded(saved, 120)
        val about = upgraded.features.single().faceTurns.single().about as TurnAxis.Fixed
        assertEquals(listOf(0.0, 10.0, 20.0), about.origin.map { kotlin.math.round(it * 1e6) / 1e6 }, "in the element's")
        assertMadeAlike(only(Evaluator().evaluate(turned(up, listOf(0.0, 10.0, 20.0)))), only(Evaluator().evaluate(upgraded)))
        // One turned with its element at the origin and moved after reads as now: it is kept.
        val moved = turned(up, listOf(0.0, 10.0, 20.0))
        assertEquals(moved, upgraded(moved, 120))
    }

    @Test
    fun aFileFromBeforeIsUpgradedOnceEvaluatedAndOneWrittenNowIsNot() {
        val text = DocumentFormat.encode(Document.of(turned(listOf("0 mm", "0 mm", "5 mm"), listOf(0.0, 10.0, 25.0))))
        assertEquals(120, DocumentFormat.decode(text.replace("\"version\": ${Document.VERSION}", "\"version\": 120")).upgradeFrom)
        assertEquals(null, DocumentFormat.decode(text).upgradeFrom)
    }
}
