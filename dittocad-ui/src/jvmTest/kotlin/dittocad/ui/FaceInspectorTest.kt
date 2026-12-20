package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A face picked shows the feature that made it, whole and to edit, its own measures after (report 358); a feature's
 * inspector has Edit, and Delete as an icon (report 359).
 */
@OptIn(ExperimentalTestApi::class)
class FaceInspectorTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
        "block",
    )
    private val workspace = Workspace(session)

    private fun filleted(): FaceKey {
        val faces = setOf(FaceName("F1.top"), FaceName("F1.side0"))
        val edge = Blends.edgesBetween(session.evaluation.solids.getValue(BodyId("F1")), FaceName("F1.top"), FaceName("F1.side0")).single()
        session.view.select(Selection.Edges(listOf(EdgeKey("F1", edge, faces))))
        assertTrue(workspace.runCommand(Commands.FILLET))
        assertEquals(session.part.features.last().id, session.view.operation, "made, it goes on taking picks in its own context")
        // Done with: its context left, as Escape leaves it.
        session.view.enter(null)
        val round = session.evaluation.solids.getValue(BodyId("F1")).faces.first { it.name.value.startsWith("F2[") }
        return FaceKey("F1", round)
    }

    @Test
    fun aFilletsFaceShowsTheFilletToEditThenItsOwnMeasures() = uiTest {
        val round = filleted()
        val fillet = session.part.features.last()
        session.view.select(Selection.Faces(listOf(round)))
        setContent { DittoTheme { InspectorContent(session) } }
        assertEquals(1, onAllNodes(hasTestTag("$NUMBER_FIELD:Radius")).fetchSemanticsNodes().size, "the fillet's radius, once")
        listOf("Face", "Area", "Perimeter").forEach {
            assertTrue(onAllNodes(hasText(it)).fetchSemanticsNodes().isNotEmpty(), "$it shown")
        }
        // Report 531: "we do not show these 3 controls of parent on the inspector of child face".
        listOf("Shape", "Edit", SUPPRESS, "Delete", SEPARATE_VOLUMES).forEach {
            assertTrue(onAllNodes(hasText(it)).fetchSemanticsNodes().isEmpty(), "the fillet's $it is its own, not its face's")
        }
        assertEquals(1, onAllNodes(hasText(MATERIAL)).fetchSemanticsNodes().size, "one Material, the face's")
        assertEquals(fillet.name, session.part.features.last().name)
    }

    @Test
    fun aSideFaceOffersNoneOfItsExtrusionsKindOrProfileAndADragAddsNoRow() = uiTest {
        val faces = session.evaluation.solids.getValue(BodyId("F1")).faces
        session.view.select(Selection.Faces(listOf(FaceKey("F1", faces.single { it.name == FaceName("F1.side0") }))))
        setContent { DittoTheme { InspectorContent(session) } }
        listOf("Type", "Profile", "Rectangle", "Extrusion").forEach {
            assertTrue(onAllNodes(hasText(it)).fetchSemanticsNodes().isEmpty(), "a side face shows no $it")
        }
        val rows = onAllNodes(hasText("Width") or hasText("Height") or hasTestTag("$NUMBER_FIELD:Width")).fetchSemanticsNodes().size
        session.beginGesture()
        session.update(FeatureId("F1")) { it }
        waitForIdle()
        assertEquals(
            rows,
            onAllNodes(hasText("Width") or hasText("Height") or hasTestTag("$NUMBER_FIELD:Width")).fetchSemanticsNodes().size,
        )
        session.endGesture()
    }

    @Test
    fun anExtrusionsFaceShowsTheExtrusion() = uiTest {
        val top = session.evaluation.solids.getValue(BodyId("F1")).faces.single { it.name == FaceName("F1.top") }
        session.view.select(Selection.Faces(listOf(FaceKey("F1", top))))
        setContent { DittoTheme { InspectorContent(session) } }
        listOf("Width", "Height", "Distance").forEach {
            assertEquals(1, onAllNodes(hasTestTag("$NUMBER_FIELD:$it")).fetchSemanticsNodes().size, "the extrusion's $it, once")
        }
    }

    @Test
    fun anExtrusionsFaceShowsNoneOfWhatPlacesItAndOnlyItsFarEndHowFarItRuns() = uiTest {
        val faces = session.evaluation.solids.getValue(BodyId("F1")).faces
        fun pick(name: String) = session.view.select(Selection.Faces(listOf(FaceKey("F1", faces.single { it.name == FaceName(name) }))))
        pick("F1.side0")
        setContent { DittoTheme { InspectorContent(session) } }
        fun showing(label: String) = onAllNodes(hasText(label)).fetchSemanticsNodes().isNotEmpty()
        listOf("Extent", "Distance", "Plane", LOCATION_ROW, SEPARATE_VOLUMES).forEach {
            assertFalse(showing(it), "a side face shows no $it")
        }
        pick("F1.top")
        waitForIdle()
        listOf("Extent", "Distance").forEach { assertTrue(showing(it), "the far end shows $it") }
        listOf("Plane", LOCATION_ROW, SEPARATE_VOLUMES).forEach { assertFalse(showing(it), "the far end shows no $it") }
        session.view.select(Selection.Feature(FeatureId("F1")))
        waitForIdle()
        listOf("Extent", "Distance", "Plane", LOCATION_ROW).forEach { assertTrue(showing(it), "the extrusion itself shows $it") }
        // A new volume adds: it splits nothing, so it has no switch for pieces.
        assertFalse(showing(SEPARATE_VOLUMES), "a new volume shows no $SEPARATE_VOLUMES")
    }

    @Test
    fun deleteIsAnIconAndDeletesTheFeature() = uiTest {
        filleted()
        val fillet = session.part.features.last()
        session.view.select(Selection.Feature(fillet.id))
        setContent { DittoTheme { InspectorContent(session) } }
        // A compact icon named in its tooltip (regression case 696).
        assertTrue(onAllNodes(hasText(DELETE_TITLE)).fetchSemanticsNodes().isEmpty(), "no worded Delete button")
        assertTrue(onAllNodes(hasContentDescription(DELETE_TITLE)).fetchSemanticsNodes().isNotEmpty(), "a Delete icon")
        onNodeWithTag(DELETE_TITLE).performClick()
        waitForIdle()
        assertTrue(session.part.features.none { it.id == fillet.id }, "the fillet deleted")
    }
}
