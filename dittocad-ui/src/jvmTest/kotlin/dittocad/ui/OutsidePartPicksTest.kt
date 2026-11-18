package dittocad.ui

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Report 592: looked at whole, the document's parts' edges and vertices are picked as themselves, to measure or place
 * by, while a click on a face still picks its whole part.
 */
class OutsidePartPicksTest {
    // Two boxes, each a part of its own, 30 mm apart along x.
    private val session = Session(Part(), "doc").apply {
        add("left", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm"))
        addPart()
        add("right", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("40 mm", "0 mm", "0 mm")))
        view.enterPart(null)
    }
    private val pickables = Pickables(session.view.shown)
    private val parts = session.document.parts.map { it.id }

    private fun edgeOf(index: Int) = pickables.edges.map { it.key }.first { session.view.drawing.partOf(it.body) == parts[index] }

    @Test
    fun anEdgeAndAVertexArePickedAsThemselvesAndAFaceAsItsPart() {
        val edge = edgeOf(0)
        session.view.select(Pick.OnEdge(edge))
        assertEquals(Selection.Edges(listOf(edge)), session.view.selection)
        val vertex = pickables.vertices.keys.first()
        session.view.select(Pick.OnVertex(vertex))
        assertEquals(Selection.Vertices(listOf(vertex)), session.view.selection)
        val face = session.view.shown.faces.first { session.view.drawing.partOf(it.body) == parts[1] }
        session.view.select(Pick.OnFace(face))
        assertEquals(Selection.Part(parts[1]), session.view.selection, "a face still picks its whole part")
    }

    @Test
    fun nothingThatEditsAPartActsOnItsEdgesOrVerticesFromOutsideIt() {
        val workspace = Workspace(session)
        listOf(Pick.OnEdge(edgeOf(1)), Pick.OnVertex(pickables.vertices.keys.first())).forEach { pick ->
            session.view.select(pick)
            val offered = workspace.commands.filter { it.inMenu(workspace) }
            assertTrue(offered.all { it.category == Commands.VIEW }, "only the view's: ${offered.map { it.id }}")
            assertTrue(offered.any { it.id == Commands.FRAME_SELECTION }, "framed, as anything picked is")
            assertFalse(workspace.runCommand(Commands.FILLET), "a fillet waits for the part to be opened")
        }
    }

    @Test
    fun twoEdgesOfTwoPartsShowTheDistanceBetweenThem() {
        val (left, right) = edgeOf(0) to edgeOf(1)
        session.view.select(Pick.OnEdge(left))
        session.view.select(Pick.OnEdge(right), adding = true)
        assertEquals(Selection.Edges(listOf(left, right)), session.view.selection)
        assertTrue(annotationsOf(session).isNotEmpty(), "what lies between them is shown")
    }
}
