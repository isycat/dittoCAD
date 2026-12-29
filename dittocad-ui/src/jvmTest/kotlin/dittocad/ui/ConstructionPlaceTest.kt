package dittocad.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Construction shows the place it really stands at, its location, an attribute of it, and Move moves it by that. While a
 * link holds it, the link says where: its place is shown and not set, and Move does not take it.
 */
@OptIn(ExperimentalTestApi::class)
class ConstructionPlaceTest {
    private val session = Session(
        Part().adding("prism", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "10 mm / 3")).first,
        "prism",
    )
    private val workspace = Workspace(session)

    /** A plane made on the prism's top, tied to it, picked. */
    private fun planeOnTop(): FeatureId {
        val top = session.view.shown.faces.first { it.name.value.endsWith(".top") }
        session.view.select(Selection.Faces(listOf(top)))
        assertTrue(workspace.runCommand(Commands.PLANE_ON_FACE))
        if (session.view.tool != null || session.view.operation != null) workspace.runKeys("Enter")
        return session.part.features.last().id.also(::pick)
    }

    private fun pick(feature: FeatureId) = session.view.select(Selection.Feature(feature))

    private fun heightOf(plane: FeatureId) = assertIs<DatumGeometry.Plane>(session.evaluation.datums[plane]).frame.origin.z

    private fun ComposeUiTest.location(): List<String> = listOf("x", "y", "z").map { axis ->
        val shown = onNode(
            hasContentDescription("$LOCATION_ROW ${axis.uppercase()}") and hasAnyAncestor(hasTestTag("$XYZ_FIELD:$LOCATION_ROW")),
        ).fetchSemanticsNode()
        nodesUnder(shown).firstNotNullOf { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }.removeSuffix("mm").trim()
    }

    private fun nodesUnder(node: androidx.compose.ui.semantics.SemanticsNode): List<androidx.compose.ui.semantics.SemanticsNode> =
        listOf(node) + node.children.flatMap(::nodesUnder)

    private fun ComposeUiTest.saysThrough() = onAllNodes(hasText(Language.spoken.through())).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun anUnlinkedPlaneShowsWhereItStandsAndMMovesItFromThere() = uiTest {
        val plane = planeOnTop()
        session.unlink(plane)
        pick(plane)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertEquals("3.3333", location()[2], "its inspector says how high it stands")
        assertTrue(!saysThrough(), "and no other place")
        assertTrue(workspace.runKeys("M"))
        assertNotNull(session.view.tool, "M takes the plane")
        waitForIdle()
        assertEquals("3.3333", location()[2], "the move tool too")
        val arrow = assertNotNull(handlesShown(session)).second.single()
        assertEquals(HandleName.LOCATION[2], arrow.name, "one arrow, along its normal")
        session.dragTo(plane, assertNotNull(arrow.drag(arrow.length + 5.0)))
        assertTrue(workspace.runKeys("Enter"))
        assertEquals(8.3333, heightOf(plane), 1e-9, "5 mm higher")
        val datum = (session.part.feature(plane).definition as ConstructionFeature).datum
        assertEquals(Datum.Plane(SketchPlane.XY), datum, "by its location alone")
        session.undo()
        assertEquals(3.3333, heightOf(plane), 1e-9, "one edit")
    }

    @Test
    fun aLinkedPlaneShowsWhereItsLinkHoldsItAndMLeavesIt() = uiTest {
        val plane = planeOnTop()
        assertEquals("0 mm, 0 mm, 3.3333 mm", session.heldPlaceOf(plane))
        assertEquals(emptyList(), session.moversOf())
        session.update(session.part.features.first().id) {
            it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "20 mm"))
        }
        assertEquals("0 mm, 0 mm, 20 mm", session.heldPlaceOf(plane), "it follows the top")
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertTrue(!saysThrough(), "and no other place")
    }

    /** One made by numbers of its own and then moved shows its one place: what it was drawn at and its move, together. */
    @Test
    fun aPlaneMadeByNumbersMovesFromWhereTheyPutIt() {
        val datum = Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "5 mm"))
        session.add("deck", ConstructionFeature(datum))
        val plane = session.part.features.last().id
        pick(plane)
        assertTrue(workspace.runKeys("M"))
        val mover = Mover.Volume(plane)
        assertEquals("5 mm", session.standingOf(mover)?.first?.get(2))
        session.dragTo(null, listOf(Change(Target.Location(mover, 2), "12 mm")))
        workspace.runKeys("Enter")
        assertEquals(12.0, heightOf(plane), 1e-9)
        assertEquals("12 mm", session.standingOf(mover)?.first?.get(2))
        assertNull(session.view.tool)
        pick(plane)
        assertTrue(!session.canScale() && !session.canSetOrigin(), "a plane has no size to scale, nor an origin but its place")
    }
}
