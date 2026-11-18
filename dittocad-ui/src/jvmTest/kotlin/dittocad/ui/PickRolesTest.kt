package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import dittocad.viewport.VertexKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §1, no selection-order rituals: where two picks take roles, which one moves is shown on the model,
 * and Swap roles swaps them, so the order they were picked in never has to be redone.
 */
@OptIn(ExperimentalTestApi::class)
class PickRolesTest {
    // A 40 x 30 block from the origin, 20 tall.
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first

    private fun Session.flat(normal: Vec3): FaceKey = view.shown.faces.first { key ->
        key.face.surface is Plane && key.face.normalAt(key.face.edges.first().midpoint).distanceTo(normal) < 1e-9
    }

    private fun Session.corner(at: Vec3): VertexKey = view.shown.faces.firstNotNullOf { key ->
        key.face.edges.map { it.startVertex }.firstOrNull { it.position.distanceTo(at) < 1e-9 }?.let { VertexKey(key.body, it, emptySet()) }
    }

    @Test
    fun ofTwoFacesTheSecondMovesAndSwappingRolesHoldsTheOther() {
        val session = Session(block, "block")
        val workspace = Workspace(session)
        val (bottom, top) = session.flat(-Vec3.Z) to session.flat(Vec3.Z)
        session.view.select(Selection.Faces(listOf(bottom, top)))
        assertEquals(20.0, assertNotNull(session.pickRoles()).moves.z, 1e-9, "the top, picked second, moves")
        assertTrue(workspace.runCommand(RoleCommands.SWAP_ROLES))
        val roles = assertNotNull(session.pickRoles())
        assertEquals(0.0 to 20.0, roles.moves.z to roles.stays.z, "swapped: the bottom moves, the top stays")
        assertTrue(workspace.runCommand(Commands.LINK_DISTANCE))
        // The bottom's extension or cut is linked to the top (Model: links).
        val moved = assertIs<FaceMoveFeature>(session.part.features.last().definition)
        val held = assertIs<Anchor.OnFace>(session.document.snapLinks.single().to)
        assertEquals(bottom.face.name.value to top.face.name.value, moved.face.value to held.face.made, "the bottom held to the top")
    }

    @Test
    fun ofTwoPointsTheFirstIsPutOnTheSecondAndSwappingRolesPutsTheOtherOnIt() {
        val session = Session(block, "block")
        val (near, far) = session.corner(Vec3.ZERO) to session.corner(Vec3(40.0, 30.0, 20.0))
        session.view.select(Selection.Vertices(listOf(near, far)))
        assertEquals(Vec3.ZERO, assertNotNull(session.pickRoles()).moves, "the first moves onto the second")
        session.swapRoles()
        assertEquals(Vec3(40.0, 30.0, 20.0), assertNotNull(session.pickRoles()).moves)
    }

    @Test
    fun whereNothingMovesForAnotherThereAreNoRolesToSwap() {
        val session = Session(block, "block")
        session.view.select(Selection.Faces(listOf(session.flat(Vec3.Z))))
        assertNull(session.pickRoles())
        assertFalse(Workspace(session).available(RoleCommands.SWAP_ROLES))
    }

    @Test
    fun theRolesAreTaggedOnTheModel() = uiTest {
        val session = Session(block, "block")
        session.view.select(Selection.Faces(listOf(session.flat(-Vec3.Z), session.flat(Vec3.Z))))
        setContent { App(Workspace(session)) }
        waitForIdle()
        onNodeWithTag("$ROLE_TAG:${RoleCommands.MOVES}").assertIsDisplayed()
        onNodeWithTag("$ROLE_TAG:${RoleCommands.STAYS}").assertIsDisplayed()
    }
}
