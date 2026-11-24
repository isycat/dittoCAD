package dittocad.ui

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.VertexKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Enter edits what is picked, whatever kind of pick it is, never answering that Edit does not apply: faces open the
 * size of their first handle as a tap does; edges, vertices, picks of several kinds and a volume, which show no handle
 * of their own, open what they belong to, here the block's extrusion.
 */
class EnterEditsEveryPickTest {
    private val part = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
    private val body = Session(part, "block").evaluation.bodies.getValue(BodyId("F1"))
    private val top = FaceKey("F1", body.faces.single { it.name == FaceName("F1.top") })
    private val edge = body.edges.first { it in top.face.edges }.let { edge ->
        EdgeKey("F1", edge, body.faces.filter { edge in it.edges }.map { it.name }.toSet())
    }
    private val vertex = edge.edge.startVertex.let { at ->
        val meeting = body.faces.filter { face -> face.edges.any { at == it.startVertex || at == it.endVertex } }
        VertexKey("F1", at, meeting.map { it.name }.toSet())
    }

    private fun enterOn(selection: Selection): Session {
        val session = Session(part, "block")
        session.view.select(selection)
        assertTrue(editable(session), "Edit is offered for $selection")
        assertTrue(Workspace(session).runKeys("Enter"))
        assertNull(session.view.announced, "no message that Edit does not apply to $selection")
        return session
    }

    @Test
    fun enterOnFacesOpensTheirSizeAsATapDoes() {
        listOf(Selection.Faces(listOf(top)), Selection.Faces(listOf(top, FaceKey("F1", body.faces.first { it != top.face })))).forEach {
            assertTrue(enterOn(it).view.editingSize != null, "a size open to type for $it")
        }
    }

    @Test
    fun enterOnPicksWithNoHandleOpensWhatTheyBelongTo() {
        listOf(
            Selection.Edges(listOf(edge)),
            Selection.Vertices(listOf(vertex)),
            Selection.Mixed(listOf(top), listOf(edge), emptyList()),
            Selection.Body(BodyId("F1")),
        ).forEach { selection ->
            val tool = enterOn(selection).openTool()
            assertEquals(FeatureId("F1"), (tool as? OpenTool.Operation)?.feature?.id, "$selection opens the block's extrusion: $tool")
        }
    }
}
