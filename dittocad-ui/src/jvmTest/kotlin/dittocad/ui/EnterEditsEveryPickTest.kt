package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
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
@OptIn(ExperimentalTestApi::class)
class EnterEditsEveryPickTest {
    private val part = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
    private val body = Session(part, "block").evaluation.solids.getValue(BodyId("F1"))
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
            assertEquals(FeatureId("F1"), (tool as? OpenTool.Operation)?.feature, "$selection opens the block's extrusion: $tool")
        }
    }

    /**
     * Several rows picked, Enter opens what they share together, the first value box taking the keys, differing values
     * Mixed; what is typed sets all of them in one step, none opened alone (docs/decisions.md, 15).
     */
    @Test
    fun enterOnSeveralRowsOpensTheValuesTheyShare() = uiTest {
        val (two, second) = part.adding(
            "other",
            ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "35 mm", origin = listOf("60 mm", "0 mm", "0 mm")),
        )
        val features = listOf(FeatureId("F1"), second)
        val session = Session(two, "blocks")
        fun distance(id: FeatureId) = (session.part.feature(id).definition as ExtrudeFeature).distance
        session.view.select(Selection.Rows(features.map(Selection::Feature)))
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertTrue(editable(session), "Edit is offered for several rows")
        val steps = session.historyLength
        assertTrue(workspace.runKeys("Enter"))
        waitForIdle()
        assertNull(session.openTool(), "none of them is opened alone")
        assertNull(session.view.announced, "no message that Edit does not apply")
        // The first value both are made with, their profile's width, takes the keys; differing, it is empty and says Mixed.
        val first = typedIn(hasTestTag("$NUMBER_FIELD:Width"))
        first.assertIsFocused()
        assertEquals("", first.fetchSemanticsNode().config[SemanticsProperties.EditableText].text, "differing, it says Mixed")
        val field = typedIn(hasTestTag("$NUMBER_FIELD:${SizeField.DISTANCE.label}"))
        field.performTextReplacement("25 mm")
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf("25 mm", "25 mm"), features.map(::distance), "both set")
        assertEquals(steps + 1, session.historyLength, "in one step")
        session.undo()
        assertEquals(listOf("20 mm", "35 mm"), features.map(::distance), "one undo puts both back")
    }

    @Test
    fun enterOnSeveralRowsSharingNoValueGivesTheInspectorTheKeys() {
        val (two, second) = part.adding("other", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "35 mm"))
        val session = Session(two, "blocks")
        session.view.select(Selection.Rows(listOf(Selection.Feature(second), Selection.Body(BodyId("F1")))))
        assertTrue(Workspace(session).runKeys("Enter"))
        assertEquals(InspectorFocus(null), session.view.focusing, "the inspector takes the keys")
        assertNull(session.openTool(), "none of them is opened alone")
    }
}
