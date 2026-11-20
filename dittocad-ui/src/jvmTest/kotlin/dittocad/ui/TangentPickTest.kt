package dittocad.ui

import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.makerOf
import dittocad.viewport.EdgeKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * "Select tangent edges" (docs/ux-standards.md, owner 2026-11-20): a way of picking in a tool that picks edges, never a
 * setting of a blend. With it on, a click on an edge picks the edges it runs on into smoothly too; switching it changes
 * nothing picked and is no edit.
 */
class TangentPickTest {
    // A 40 mm block, one upright corner rounded: its top's edge along side 0 runs round the arc into side 1's.
    private fun rounded(): Part = Part()
        .adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first
        .adding("corner", BlendFeature(listOf(EdgeReference(FaceReference("F1.side0"), FaceReference("F1.side1"))), "5 mm")).first

    private fun Session.topEdge(side: String): EdgeKey {
        val body = view.shown.body("F1")!!.body
        val edge = Blends.edgesBetween(body, FaceName("F1.top"), FaceName("F1.$side")).first()
        return EdgeKey("F1", edge, body.faces.filter { edge in it.edges }.map { it.name }.toSet())
    }

    private fun named(blend: BlendFeature) = blend.edgesNamed.map { setOf(it.first.value, it.second.value) }.toSet()

    @Test
    fun aClickInAFilletWaitingForItsPicksTakesTheEdgesItRunsOnInto() {
        val session = Session(rounded(), "tangent")
        val workspace = Workspace(session)
        assertTrue(workspace.runCommand(Commands.FILLET), "the fillet opens, waiting for its picks")
        assertTrue(session.picksEdges, "a tool that picks edges")
        session.view.selectTangentEdges = true
        session.view.select(Pick.OnEdge(session.topEdge("side0")))
        val blend = session.part.features.last().definition as? BlendFeature
        val sides = blend?.let(::named).orEmpty()
        assertEquals(3, sides.size, "the edge, the arc and side 1's edge: $sides")
        assertTrue(sides.all { "F1.top" in it }, "all along the top: $sides")
    }

    @Test
    fun switchingItChangesNothingPickedAndIsNoEdit() {
        val start = rounded().adding(
            "round",
            BlendFeature(listOf(EdgeReference(FaceReference("F1.side2"), FaceReference("F1.top"))), "1 mm"),
        )
        val session = Session(start.first, "tangent")
        val round = start.second
        session.view.enter(null, round)
        assertTrue(session.picksEdges, "a blend in its edit context picks edges")
        val before = session.part
        val steps = session.historyLength
        session.view.selectTangentEdges = true
        assertEquals(before, session.part, "switching it on changes nothing picked")
        assertEquals(steps, session.historyLength, "and is nothing to undo")
        val lit = session.edgesUnder(session.topEdge("side0"))
        assertEquals(3, lit.size, "the pointer on the edge lights the run a click picks: $lit")
        val input = session.inputAt(round, Under(Pick.OnEdge(session.topEdge("side0"))))
        assertEquals(
            (input as? Input.Edges)?.edges?.toSet(),
            lit.mapNotNull(::edgeReferenceOf).toSet(),
            "what is lit is what the click takes",
        )
        session.toggleInput(round, checkNotNull(input))
        val blend = session.part.feature(round).definition as BlendFeature
        assertEquals(4, named(blend).size, "side 2's edge, and the three of the run: ${named(blend)}")
        assertFalse(
            blend.edgesNamed.any { edge ->
                listOf(edge.first, edge.second).any { makerOf(FaceName(it.value)) == round }
            },
            "never its own",
        )
        val picked = session.part
        session.view.selectTangentEdges = false
        assertEquals(picked, session.part, "switching it off changes nothing picked")
        session.undo()
        assertEquals(before, session.part, "one undo takes back the click, not the switch")
    }

    @Test
    fun outsideAToolAClickPicksTheEdgeAlone() {
        val session = Session(rounded(), "tangent")
        session.view.selectTangentEdges = true
        assertFalse(session.picksEdges)
        val edge = session.topEdge("side0")
        assertEquals(listOf(edge), session.edgesUnder(edge), "the pointer lights the edge alone")
        session.view.select(Pick.OnEdge(edge))
        assertEquals(Selection.Edges(listOf(edge)), session.view.selection)
    }
}
